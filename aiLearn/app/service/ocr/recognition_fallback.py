"""Bounded recovery from the same original question pixels."""

import json

import cv2
import numpy as np

from app.service.ocr.qwen_web import QwenWebUnavailable, enabled as web_recovery_enabled, request_json
from app.core.logger import logger
from app.service.ocr.inline_structures import STRUCTURE_PROMPT, STRUCTURE_VERIFY, attach_structures
from app.service.ocr.choice_answers import option_map
from app.service.ocr.question_blocks import choice_handwriting, is_choice
from app.service.ocr.independent_routes import (
    CHOICE_MARK_TRANSCRIPTION, CHOICE_MARK_VERIFICATION, _validated_vision_material, read_region,
)


def material_valid(material, handwriting):
    stem = material.get("content") or ""
    options = material.get("options") or []
    if (not stem.strip() or material.get("review_reason")
            or stem.count("(") != stem.count(")") or stem.count("（") != stem.count("）")
            or options and not option_map(options)):
        return False
    return not handwriting or material.get("handwriting_status") in ("ok", "blank", "conflict")


def qwen_region(image, number, subject, handwriting, collector, service):
    """Verify a scoped transcription with a second read before it can enter grading."""
    if not web_recovery_enabled():
        raise ValueError("千问网页版兜底已关闭")
    first = read_region("qwen_web", image, number, subject, handwriting, collector, service)
    if not material_valid(first, handwriting):
        raise ValueError("千问转写未确认原题")
    evidence = {key: first.get(key) for key in ("content", "options", "handwriting_text", "handwriting_status", "figure_description")}
    verified = request_json(service._encode_crop_to_base64(image), (
        f"对照原图严格检查第{number}题的以下转写。逐项核对题号、数字、符号、条件、"
        "所有选项字母及内容，以及图表的坐标刻度、数值和关系，不能补写原图未确认的信息。"
        + ("核对实际手写作答或确实空白。" if handwriting else "忽略手写。")
        + (CHOICE_MARK_VERIFICATION if handwriting else "")
        + '只返回 {"verified":true} 或 {"verified":false}。\n'
        + json.dumps(evidence, ensure_ascii=False)
    ), "vision_region_verify", collector, 120)
    if not isinstance(verified, dict) or verified.get("verified") is not True:
        raise ValueError("千问转写与原图核验未通过")
    return {**first, "recognition_source": "qwen"}


def qwen_crop_batches(crops):
    """Keep original pixels and bound the height of a composite where possible."""
    batch, height = [], 0
    for number, pixels in crops:
        tile_height = pixels.shape[0] + 48
        if batch and (len(batch) == 4 or height + tile_height > 3600):
            yield batch
            batch, height = [], 0
        batch.append((number, pixels))
        height += tile_height
    if batch:
        yield batch


def qwen_regions(crops, handwriting, collector, service, save_structure=None, *, references=None):
    """Transcribe and verify a batch without assigning one crop's answer to another."""
    width = max(pixels.shape[1] for _, pixels in crops)
    height = sum(pixels.shape[0] + 48 for _, pixels in crops)
    canvas = np.full((height, width, 3), 255, dtype=np.uint8)
    labels = {}
    top = 0
    for index, (number, pixels) in enumerate(crops, 1):
        tile = f"T{index}"
        labels[tile] = str(number)
        cv2.putText(canvas, tile, (10, top + 32), cv2.FONT_HERSHEY_SIMPLEX, 0.9, (0, 0, 0), 2)
        canvas[top + 48:top + 48 + pixels.shape[0], :pixels.shape[1]] = pixels
        top += pixels.shape[0] + 48
    encoded = service._encode_crop_to_base64(canvas)
    references_by_tile = {tile: references[number] for tile, number in labels.items()
                          if references and references.get(number)}
    reference_context = ("\n同版印刷题目，仅用于区分印刷与手写、核对选项，不能补写学生答案："
                         + json.dumps(references_by_tile, ensure_ascii=False)) if references_by_tile else ""
    first = request_json(encoded, (
        "图中每个 T 标签下方是独立题目切片。只读本区，勿串题、解题或补写。"
        "核对印刷题号、完整题干、选项及图表。看不到预期题号或印刷内容不全时 complete=false。"
        + ("分离实际手写。只有完整作答区可见且确实空白才写 blank，裁切不全或无法核实写 unknown。"
           if handwriting else "忽略手写，answer 为空，status=unknown。")
        + (CHOICE_MARK_TRANSCRIPTION if handwriting else "")
        + (STRUCTURE_PROMPT if save_structure else "")
        + '返回以 T 标签为键的 JSON，例如 {"T1":{"number":1,"complete":true,"stem":"题干",'
          '"options":[{"label":"A","text":"选项"}],"answer":"","status":"blank","figure":""}}。'
        + "标签和预期题号：" + json.dumps(labels, ensure_ascii=False)
        + reference_context
    ), "vision_regions_transcription", collector, 6000)
    candidates = {}
    for tile, number in labels.items():
        try:
            material = _validated_vision_material(first.get(tile), number)
        except (TypeError, ValueError, AttributeError):
            continue
        if material_valid(material, handwriting):
            candidates[tile] = {**material, "structures": first[tile].get("structures")} if save_structure else material
    if not candidates:
        return {}
    verified = request_json(encoded, (
        "逐区重新对照原图核验下列转写。题号、条件、公式、选项、图表及要求核验的手写必须与同一切片一致。"
        + ("核对实际手写或确实空白。" if handwriting else "无需检查手写。")
        + (CHOICE_MARK_VERIFICATION if handwriting else "")
        + (STRUCTURE_VERIFY if save_structure else "")
        + '只返回 {"verified_tiles":["T1"]}，无法确认就不要列入。'
        + json.dumps({tile: {"number": labels[tile], **material} for tile, material in candidates.items()},
                     ensure_ascii=False) + reference_context
    ), "vision_regions_verify", collector, 300)
    tiles = verified.get("verified_tiles")
    if not isinstance(tiles, list):
        return {}
    recovered = {}
    images = dict(crops)
    for tile, material in candidates.items():
        if tile not in tiles:
            continue
        number = labels[tile]
        if save_structure:
            try:
                material = attach_structures(material, images[number],
                                             lambda index, crop: save_structure(number, index, crop))
            except ValueError as error:
                logger.warning("化学结构图裁切未通过 question=%s reason=%s", number, error)
                continue
        recovered[number] = {**material, "recognition_source": "qwen"}
    return recovered


def baidu_region_with_fallback(image, number, subject, handwriting, collector, service):
    latest = {}
    for attempt in range(2):
        try:
            latest = read_region("baidu", image, number, subject, handwriting, collector, service)
            if material_valid(latest, handwriting):
                return {**latest, "recognition_source": "baidu"}
        except Exception as error:
            logger.warning("百度区域识别失败 question=%s attempt=%d error=%s", number, attempt + 1, type(error).__name__)
    try:
        return qwen_region(image, number, subject, handwriting, collector, service)
    except Exception as error:
        logger.warning("千问兜底未通过 question=%s error=%s", number, type(error).__name__)
    return {**latest, "review_reason": latest.get("review_reason") or "百度重读及千问兜底未能可靠确认，得分待定",
            "recognition_source": "baidu", "handwriting_status": "unknown"}


def read_card_with_fallback(route, image, service, collector):
    from app.service.ocr.independent_routes import recognize_card

    try:
        result = recognize_card(route, image, service, collector)
        if route != "qwen_web" and not result.strip() and web_recovery_enabled():
            raise ValueError("主 OCR 未读到答题卡文本")
        return result
    except Exception as error:
        if route == "qwen_web" or not web_recovery_enabled():
            raise
        logger.warning("答题卡转千问兜底，主识别=%s，原因=%s", route, type(error).__name__)
        return recognize_card("qwen_web", image, service, collector)


def question_needs_vision(question, handwriting):
    if question.get("recognition_source") == "qwen":
        return False
    review = question.get("review_reason") or ""
    has_answer = bool((question.get("student_answer") or question.get("handwriting_text") or "").strip())
    return (not (question.get("content") or "").strip()
            or bool(review)
            or bool(handwriting and (question.get("answer_unconfirmed")
                     or question.get("handwriting_status") in ("unknown", "unreadable")
                     or not has_answer and (question.get("handwriting_status") != "blank"
                                            or is_choice(question)))))


def merge_vision_question(question, result, handwriting):
    """Use confirmed transcription to fill the failed fields of the same printed question."""
    if not result.get("content") or result.get("review_reason"):
        return
    old_content = question.get("content") or ""
    review = question.get("review_reason") or ""
    has_inline_structures = bool(result.get("structures") and result.get("figure_paths"))
    previous_figures = question.get("figure_paths") or []
    if (has_inline_structures or not old_content.strip()
            or review and not review.startswith(("区域内卷面作答", "学生选项"))):
        for key in ("content", "options", "type", "figure_description", "use_figure_description",
                    "crop_path", "figure_paths", "page_region"):
            if result.get(key):
                question[key] = result[key]
        question["use_printed_formulas"] = False
        if has_inline_structures:
            question["figure_paths"] = list(dict.fromkeys([*result["figure_paths"], *previous_figures]))
            question["has_figure"] = True
    old_answer = (question.get("student_answer") or question.get("handwriting_text") or "").strip()
    if handwriting and (not old_answer or question.get("answer_unconfirmed")
                        or question.get("handwriting_status") in ("unknown", "unreadable")):
        answer = result.get("handwriting_text", "")
        status = result.get("handwriting_status")
        conflict = bool(result.get("choice_mark_conflict"))
        if answer and is_choice(question):
            labels = choice_handwriting(answer)
            options = option_map(question.get("options"))
            if not labels or not options or options != option_map(result.get("options")) or not set(labels) <= options.keys() or (
                    question.get("type") == "单选题" and len(labels) != 1):
                answer, status, conflict = "", "unknown", True
            else:
                answer = labels
        question.update(student_answer=answer, handwriting_text=answer, handwriting_status=status,
                        choice_mark_conflict=conflict,
                        answer_unconfirmed=conflict or bool(result.get("answer_unconfirmed")))
        if answer:
            question["handwriting_source"] = result.get("handwriting_source") or "qwen_web:crop"
    if review:
        question["ocr_diagnostic"] = review
        question.pop("review_reason", None)
    question.pop("provider_grade", None)
    question["recognition_source"] = "qwen"


def read_question_with_fallback(image, number, handwriting, collector, service, page_index, subject):
    from app.service.ocr.baidu_grading import recognize_original_question
    from app.service.ocr.independent_routes import recognize_page

    question = None
    try:
        question = recognize_original_question(image, number, handwriting, collector, service, page_index)
        if not question_needs_vision(question, handwriting) or not web_recovery_enabled():
            return question
    except Exception:
        if not web_recovery_enabled():
            raise
    logger.info("启动单题千问兜底 page=%d question=%s", page_index + 1, number)
    if question and question.get("crop_path"):
        try:
            pixels, _ = service._safe_imread(question["crop_path"])
            if pixels is not None:
                recovered = qwen_region(pixels, number, subject, handwriting, collector, service)
                merge_vision_question(question, recovered, handwriting)
                return question
        except Exception as error:
            logger.warning("千问切片复读失败 question=%s error=%s", number, type(error).__name__)
    directory = service._make_crop_batch_dir("qwen_question")

    def save(item, pixels):
        path = directory / f"p{page_index}_q{item}.png"
        if not service._imwrite_safe(path, pixels):
            raise ValueError("千问恢复切片保存失败")
        return str(path)

    try:
        recovered, _ = recognize_page("qwen_web", image, subject, handwriting, collector, service, save,
                                      page_index, vision_fallback=True)
        for candidate in recovered:
            if (str(candidate.get("number")) == str(number) and candidate.get("crop_path")
                    and candidate.get("content") and not candidate.get("review_reason")):
                if question:
                    merge_vision_question(question, candidate, handwriting)
                    return question
                return candidate
    except Exception as error:
        logger.warning("千问原页单题回读失败 question=%s error=%s", number, type(error).__name__)
    web_error = getattr(collector, "qwen_web_error", None)
    if question:
        if isinstance(web_error, str) and web_error:
            question["ocr_diagnostic"] = web_error
        return question
    if isinstance(web_error, str) and web_error:
        raise QwenWebUnavailable(web_error)
    raise ValueError("主 OCR 和千问网页版都未能核验该题")
