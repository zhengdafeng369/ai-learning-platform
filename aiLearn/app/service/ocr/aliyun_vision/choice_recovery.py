"""Repair incomplete multiple-choice material from the printed question crop."""
import re
from string import ascii_uppercase

from app.core.logger import logger
from app.service.ocr.subject_rules import subject_rule

from .vision_api import parse_json_response

_EMBEDDED_OPTION = re.compile(r"[B-H]\s*[.．、:：)）]\s*\S")


def complete_options(options):
    """Only trust contiguous unique labels starting at A, and reject merged option text."""
    if not all(isinstance(option, dict) and isinstance(option.get("text"), str) for option in options):
        return False
    labels = [str(option.get("label") or "").strip().upper() for option in options]
    return (
        2 <= len(labels) <= 8
        and sorted(labels) == list(ascii_uppercase[:len(labels)])
        and all(option.get("text", "").strip() and not _EMBEDDED_OPTION.search(option["text"])
                for option in options)
    )


def recover_choices(client, image, subject, collector):
    """Use source pixels and request transcription only, never infer a missing choice."""
    prompt = (
        "这是一道题的试卷原图。逐字转录印刷题干和全部选项，忽略手写、页眉和其他题。"
        "保留原有的每个填空位置并转为____；连续排在同一行的选项也须拆开，保留各选项字母。"
        "公式和文字必须来自原图，禁止解题、纠错或猜测看不清的选项。"
        "返回 JSON 对象，字段 stem（印刷题干，不含题号、分值和选项）、"
        "options（按顺序的 [{\"label\":\"A\",\"text\":\"选项内容\"}]）、"
        "complete（所有印刷题干和选项均可确认时才为 true）。\n"
        + subject_rule(subject, "recognition")
    )
    try:
        data = parse_json_response(client.analyze_paper(
            image, prompt, token_collector=collector, stage="vision_choice_material", max_tokens=900))
        if not isinstance(data, dict) or data.get("complete") is not True:
            return None
        stem, options = data.get("stem"), data.get("options")
        if (not isinstance(stem, str) or not stem.strip() or not isinstance(options, list)
                or not complete_options(options)):
            return None
        return stem.strip(), [{"label": str(item["label"]).strip().upper(), "text": item["text"].strip()}
                              for item in options]
    except Exception as error:
        logger.warning("选择题原图补录失败，errorType=%s", type(error).__name__)
        return None
