"""Match uploaded OCR questions to the published paper before applying its answer key."""
import json
import re
import unicodedata
from difflib import SequenceMatcher

from sqlalchemy import text
from sqlalchemy.exc import ProgrammingError

from app.core.logger import logger
from app.service.ocr.choice_answers import translate_answer


def apply_assignment_reference(db, practice_id, questions):
    try:
        raw = db.execute(text("""
            SELECT a.draft FROM t_class_paper_submission s
            JOIN t_class_paper_assignment a ON a.id=s.assignment_id
            WHERE s.practice_id=:practice_id AND a.published_at IS NOT NULL
        """), {"practice_id": practice_id}).scalar()
    except ProgrammingError as error:
        # The OCR worker also supports schemas from before the assignment migration.
        if getattr(error.orig, "args", (None,))[0] == 1146:
            return
        raise
    if raw is None:
        return
    blueprint = (raw if isinstance(raw, dict) else json.loads(raw))["blueprint"]
    rows = {row["id"]: row for row in blueprint["rows"]}
    items = {item["id"]: item["exercise"] for item in blueprint["items"]}
    matched = 0
    for question in questions:
        if "page_region" in question and question.get("review_reason"):
            continue
        row = rows.get(question["number"])
        item = items.get(question["number"])
        if not item or not row or not stems_match(item["stem"], question.get("content") or ""):
            question["review_reason"] = "识别题干与发布试卷未可靠匹配，请核对上传页和题号"
            continue
        choices = item.get("choices") or []
        answer = item["answer"].strip()
        if row["type"] in ("选择题", "多选题"):
            if answer in choices:
                answer = chr(ord("A") + choices.index(answer))
            original = [{"label": chr(ord("A") + i), "text": choice} for i, choice in enumerate(choices)]
            answer = translate_answer(answer, original, question.get("options"), row["type"] == "多选题")
            if not answer:
                question["review_reason"] = "识别选项与发布试卷选项内容未能一致匹配，待复核"
                continue
        question["published_answer"] = answer
        question["score"] = row["score"]
        question["type"] = row["type"]
        matched += 1
    logger.info("发布试卷题目匹配，practice_id=%d，匹配=%d，OCR题数=%d，发布题数=%d",
                practice_id, matched, len(questions), len(rows))


def _comparable_stem(stem):
    stem = unicodedata.normalize("NFKC", stem)
    stem = re.sub(r"^\s*\d{1,3}\s*[.、:)]\s*(?:\(\s*\d+(?:\.\d+)?\s*分\s*\))?", "", stem)
    replacements = {"\\times": "×", "\\div": "÷", "\\cdot": "·", "−": "-", "\\angle": "∠"}
    for original, rendered in replacements.items():
        stem = stem.replace(original, rendered)
    return re.sub(r"[\s$}{，。？！,?!]", "", stem)


def stems_match(published, recognized):
    expected = _comparable_stem(published)
    actual = _comparable_stem(recognized)
    if not expected or not actual:
        return False
    if expected == actual or len(expected) >= 12 and expected in actual:
        return True
    # A number change may turn a similar-looking item into a different problem.
    if re.findall(r"\d+(?:\.\d+)?|[+×÷=<>−-]", expected) != re.findall(r"\d+(?:\.\d+)?|[+×÷=<>−-]", actual):
        return False
    return len(expected) >= 12 and SequenceMatcher(None, expected, actual, autojunk=False).ratio() >= 0.88
