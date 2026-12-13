"""Recover explicitly marked continuations from the two original page regions."""
import base64
import re
from pathlib import Path

from app.core.logger import logger
from app.service.ocr.question_blocks import replace_printed_stem
from app.service.ocr.subject_rules import subject_rule

from .vision_api import parse_json_response

_NEXT_PAGE = re.compile(r"续见下页|下页续|续下页|转下页|见下页续|接下页")


def _number(question):
    value = str(question.get("original_number") or question.get("number") or "")
    return int(value) if re.fullmatch(r"[1-9]\d{0,2}", value) else None


def recover_continuation_pages(pages, image_paths, client, subject, handwritten, collector, read_image, encode_image):
    """Use source images only when the printed question explicitly continues on the next page."""
    for index in range(len(pages) - 1):
        current = pages[index] or []
        if not current:
            continue
        numbered = [question for question in current if _number(question) is not None]
        if not numbered:
            continue
        question = numbered[-1]
        if not _NEXT_PAGE.search(question.get("content") or ""):
            continue

        following = pages[index + 1] or []
        number = _number(question)
        next_question = next((item for item in following
                              if _number(item) is not None and _number(item) > number), None)
        reason = "试题跨页材料未能完整转写，待复核"
        if not client.vision_available:
            question.setdefault("review_reason", reason)
            continue
        try:
            first = read_image(image_paths[index])[0]
            second = read_image(image_paths[index + 1])[0]
            start = question.get("y_min")
            end = next_question.get("y_min") if next_question else None
            if first is None or second is None or start is None:
                question.setdefault("review_reason", reason)
                continue
            parts = [encode_image(first[max(0, int(start) - 12):]),
                     encode_image(second[:int(end)] if end and int(end) > 0 else second)]
            if not all(parts):
                question.setdefault("review_reason", reason)
                continue
            prompt = (
                f"按顺序看两张图，它们是第{number}题印刷内容和作答的前后两页。"
                "仅转写该题，逐段逐句保留印刷材料、出处、题目要求和小问，按原文顺序换行。"
                "忽略页眉、页脚、续页标记和后续题。把学生卷面手写作答另放 answer 字段，"
                "绝不能把手写内容放进 stem，不能纠正、解题或补造缺失文字。"
                "仅输出 JSON：stem（完整印刷题干，不含题号或分值）、answer（原样转写，空白为空字符串）、"
                "complete（确认两页材料、设问均完整才能为 true）。\n"
                + subject_rule(subject, "recognition")
            )
            if not handwritten:
                prompt += "\n独立答题卡另行识别，此处 answer 返回空字符串。"
            for attempt in range(2):
                # Retry with the full continuation page if a detected boundary clipped the material.
                if attempt:
                    parts[1] = encode_image(second)
                    if not parts[1]:
                        break
                result = parse_json_response(client.analyze_paper(
                    parts, prompt, token_collector=collector, stage="vision_page_continuation", max_tokens=4096))
                if (isinstance(result, dict) and result.get("complete") is True
                        and isinstance(result.get("stem"), str) and result["stem"].strip()
                        and isinstance(result.get("answer"), str)):
                    break
            else:
                result = None
            if not parts[1] or result is None:
                question.setdefault("review_reason", reason)
                logger.warning("跨页原图未完整转写，学科=%s，题号=%s", subject, number)
                continue
            replace_printed_stem(question, result["stem"].strip())
            if handwritten and result["answer"].strip():
                question["handwriting_text"] = result["answer"].strip()
                question["handwriting_status"] = "ok"
                question["handwriting_source"] = "aliyun:page_continuation"
            if question.get("review_reason") in (None, reason, "卷面有作答笔迹，但未能可靠转写，待复核",
                                                  "卷面作答识别服务未返回结果，待复核"):
                question.pop("review_reason", None)
            if question.get("crop_path"):
                directory = Path(question["crop_path"]).parent
                continuation_path = directory / f"p{index + 1}_continuation_q{number}.png"
                try:
                    continuation_path.write_bytes(base64.b64decode(parts[1].partition(",")[2]))
                    question.setdefault("figure_paths", []).append(str(continuation_path))
                except OSError:
                    logger.warning("跨页原图存档失败，学科=%s，题号=%s", subject, number)
            tail = following[following.index(next_question):] if next_question is not None else []
            pages[index + 1] = tail
            logger.info("跨页原图转写完成，学科=%s，题号=%s，页=%s/%s", subject, number, index + 1, index + 2)
            yield index + 1
        except Exception as error:
            question.setdefault("review_reason", reason)
            logger.warning("跨页原图转写失败，学科=%s，题号=%s，errorType=%s", subject, number, type(error).__name__)
