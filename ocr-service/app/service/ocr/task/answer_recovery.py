"""Recover the student's actual answer after matching the printed paper."""
from collections import defaultdict
import re

from app.core.logger import logger
from app.service.ocr.choice_answers import option_map
from app.service.ocr.provider_diagnostics import safe_field
from app.service.ocr.question_blocks import choice_handwriting, is_choice
from app.service.ocr.recognition_fallback import (
    QwenWebUnavailable, merge_vision_question, question_needs_vision, qwen_crop_batches, qwen_regions,
    web_recovery_enabled,
)
from .grading import clean_student_answer, response_uncertain
from .reference_completion import printed_material_pending


def _accept_visual_answer(question, result, number):
    if not isinstance(result, dict) or str(result.get("number")) != number:
        return False
    status, answer = result.get("status"), result.get("answer")
    if not isinstance(answer, str) or status not in ("ok", "blank"):
        return False
    answer = clean_student_answer(question.get("type", "未知"), answer.strip())
    if status == "blank" and (answer or question.get("student_answer") or question.get("handwriting_text")):
        return False
    if status == "ok" and is_choice(question):
        if question.get("original_display_content") and result.get("options_match") is not True:
            return False
        answer = choice_handwriting(answer)
        options = option_map(question.get("options"))
        if not answer or not set(answer) <= options.keys() or (
                question.get("type") == "单选题" and len(answer) != 1):
            return False
    if status == "ok" and not answer:
        return False
    question.update(student_answer=answer, handwriting_text=answer, handwriting_status=status,
                    answer_unconfirmed=False, choice_mark_conflict=False,
                    handwriting_source="deepseek:crop")
    if (question.get("review_reason") or "").startswith(("区域内卷面作答", "学生选项无法可靠确认")):
        question.pop("review_reason", None)
    return True


def recover_inline_answers(questions, subject, correction, ocr, collector):
    pages = defaultdict(list)
    chemistry = "chem" in subject.lower() or "化学" in subject
    for question in questions:
        missing_structure = chemistry and re.search(
            r"(?:环|烯|烷|苯|结构简式)[^，。；]{0,12}[（(]\s*[)）]", question.get("content") or "")
        missing_answer = not question.get("student_answer") and question.get("handwriting_status") != "blank"
        if question.get("crop_path") and (question_needs_vision(question, True) or response_uncertain(question)
                                         or missing_answer or missing_structure):
            pages[question.get("page_index")].append(question)

    web_available = web_recovery_enabled()
    events = []
    structure_dir = None
    can_transcribe = correction.supports_image_transcription()
    for page, page_questions in pages.items():
        entries = []
        for question in page_questions:
            pixels, _ = ocr._safe_imread(question["crop_path"])
            if pixels is None:
                question["ocr_diagnostic"] = "作答补读失败，无法读取学生卷切片"
                continue
            entries.append((question, pixels))
        # Use the unique normalized number to batch, then validate the printed number in each tile.
        by_id = {str(question["number"]): question for question, _ in entries}
        for batch in qwen_crop_batches([(str(question["number"]), pixels) for question, pixels in entries]):
            targets = [(by_id[key], pixels) for key, pixels in batch]
            tiles = []
            by_tile = {}
            for index, (question, pixels) in enumerate(targets, 1):
                if (question.get("student_answer") and not response_uncertain(question)
                        or question.get("handwriting_status") == "blank" and not response_uncertain(question)):
                    continue
                tile = f"T{index}"
                number = str(question.get("original_number") or question["number"])
                reference = question.get("original_display_content") or ""
                image = ocr._encode_crop_to_base64(pixels) if can_transcribe else None
                if image and len(image) <= 10 * 1024 * 1024:
                    tiles.append((tile, number, reference, image))
                    by_tile[tile] = question
            if tiles:
                try:
                    results = correction.transcribe_answer_images(tiles)
                    for tile, number, _, _ in tiles:
                        accepted = _accept_visual_answer(by_tile[tile], results.get(tile), number)
                        if not accepted:
                            by_tile[tile]["ocr_diagnostic"] = "DeepSeek 未确认本切片的题号、手写作答或空白状态"
                        events.append({"source": "deepseek_vision", "number": str(by_tile[tile]["number"]),
                                       "result": "answer_confirmed" if accepted else "answer_unconfirmed"})
                except (ValueError, TypeError, RuntimeError) as error:
                    reason = safe_field(str(error))
                    logger.warning("DeepSeek切片作答补读失败 page=%s reason=%s", page, reason)
                    for question in by_tile.values():
                        question["ocr_diagnostic"] = f"DeepSeek 切片补读失败：{reason}"
                    events.append({"source": "deepseek_vision", "result": "failed", "reason": reason,
                                   "numbers": [str(question["number"]) for question in by_tile.values()]})

            if not web_available:
                continue
            pending = [(question, pixels) for question, pixels in targets
                       if printed_material_pending(question) or response_uncertain(question)
                       or chemistry and re.search(r"(?:环|烯|烷|苯|结构简式)[^，。；]{0,12}[（(]\s*[)）]",
                                                  question.get("content") or "")
                       or (not question.get("student_answer") and question.get("handwriting_status") != "blank")]
            if not pending:
                continue
            by_printed = {str(q.get("original_number") or q["number"]): q for q, _ in pending}
            if len(by_printed) != len(pending):
                # A batch with ambiguous printed numbers must not share a response key.
                continue
            crops = [(str(q.get("original_number") or q["number"]), pixels) for q, pixels in pending]
            references = {number: question.get("original_display_content") for number, question in by_printed.items()}

            def save_structure(number, index, pixels):
                nonlocal structure_dir
                if structure_dir is None:
                    structure_dir = ocr._make_crop_batch_dir("qwen_structure")
                path = structure_dir / f'p{page}_i{by_printed[number]["number"]}_structure_{index}.png'
                if not ocr._imwrite_safe(path, pixels):
                    raise ValueError("结构图切片保存失败")
                return str(path)

            try:
                results = qwen_regions(crops, True, collector, ocr,
                                       save_structure=save_structure if chemistry else None, references=references)
                for number, material in results.items():
                    question = by_printed[number]
                    observed = question.get("student_answer") or question.get("handwriting_text")
                    use_handwriting = not (observed and material.get("handwriting_status") == "blank")
                    if question.get("reference_printed_material") or question.get("_verified_reference_identity"):
                        printed = {key: question[key] for key in ("content", "options", "type") if key in question}
                        # Compare choice lettering against the reference order before accepting visual evidence.
                        if is_choice(question) and option_map(question.get("options")) != option_map(material.get("options")):
                            use_handwriting = False
                        merge_vision_question(question, material, use_handwriting)
                        question.update(printed)
                    else:
                        merge_vision_question(question, material, use_handwriting)
                    question["student_answer"] = clean_student_answer(
                        question.get("type", "未知"),
                        str(question.get("student_answer") or question.get("handwriting_text") or "").strip())
                events.append({"source": "qwen_web", "result": "crop_batch",
                               "numbers": [str(q["number"]) for q, _ in pending], "verified": len(results)})
            except (QwenWebUnavailable, ValueError, TypeError, RuntimeError, AttributeError) as error:
                reason = safe_field(str(error))
                logger.warning("千问切片作答补读失败 page=%s reason=%s", page, reason)
                for question, _ in pending:
                    question["ocr_diagnostic"] = f"千问网页版切片补读失败：{reason}"
                events.append({"source": "qwen_web", "result": "failed", "reason": reason,
                               "numbers": [str(q["number"]) for q, _ in pending]})
                if isinstance(error, QwenWebUnavailable) and error.blocking:
                    web_available = False

    for question in questions:
        if not question.get("student_answer") and (question.get("handwriting_status") != "blank"
                                                   or response_uncertain(question)):
            question["answer_unconfirmed"] = True
            question["handwriting_status"] = "unreadable"
            question.setdefault("ocr_diagnostic", "学生卷作答未可靠读出，无法确认是否空白"
                                if question.get("crop_path") else "未定位到学生作答切片，无法确认是否空白")
    return events


def reconcile_partial_card_answers(questions, subject, correction, ocr, collector):
    # 作用：答题卡未覆盖整卷时，从本次上传的学生卷切片独立补读。
    # 目的：保留两处证据，避免把漏填的答题卡或互相冲突的作答直接用于判分。
    if all(q.get("answer_sheet_matched") or q.get("answer_sheet_confirmed_blank") for q in questions):
        return []
    pairs = []
    for question in questions:
        if not question.get("crop_path"):
            continue
        candidate = dict(question, student_answer="", handwriting_text="", handwriting_status="unreadable",
                         answer_unconfirmed=True, choice_mark_conflict=False)
        candidate.pop("handwriting_source", None)
        candidate.pop("ocr_diagnostic", None)
        pairs.append((question, candidate))

    events = recover_inline_answers([candidate for _, candidate in pairs], subject, correction, ocr, collector)
    for question, candidate in pairs:
        inline = candidate.get("student_answer")
        if not inline or response_uncertain(candidate):
            continue
        card = question.get("student_answer")
        if card and card != inline:
            question.update(answer_unconfirmed=True, handwriting_status="unreadable",
                            ocr_diagnostic="卷面手写与答题卡作答不一致，请核对")
            outcome = "conflict"
        elif not card:
            question.pop("answer_sheet_ambiguous", None)
            question.pop("ocr_diagnostic", None)
            for key in ("student_answer", "handwriting_text", "handwriting_status", "handwriting_source",
                        "answer_unconfirmed", "choice_mark_conflict"):
                question[key] = candidate.get(key)
            question.update(answer_sheet_confirmed_blank=False, reference_blank=False)
            if question.get("review_reason") and not candidate.get("review_reason"):
                question.pop("review_reason")
            outcome = "inline_recovered"
        else:
            outcome = "agrees"
        events.append({"source": "inline_answer_with_card", "result": outcome,
                       "number": str(question["number"])})
    logger.info("部分答题卡卷面复核，切片数=%d，卷面补回=%d，来源冲突=%d", len(pairs),
                sum(event["result"] == "inline_recovered" for event in events),
                sum(event["result"] == "conflict" for event in events))
    return events
