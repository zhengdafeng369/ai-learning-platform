"""Match uploaded OCR questions to the published paper before applying its answer key."""
import json
import re
import unicodedata
from difflib import SequenceMatcher

from sqlalchemy import text
from sqlalchemy.exc import ProgrammingError

from app.core.logger import logger
from app.service.ocr.choice_answers import normalize_question_type, translate_answer
from app.service.ocr.question_matching import (
    MODEL_TYPE_CONFIDENCE_THRESHOLD,
    apply_decision,
    ask_model_type,
    decide_match,
    ensure_number_fields,
    number_trusted,
    type_compatible,
)


def _candidate_keys(question):
    keys = []
    for value in (question.get("number"), question.get("original_number"), question.get("number_key"),
                  question.get("question_key")):
        if value is None or value == "":
            continue
        for candidate in (value, str(value)):
            if candidate not in keys:
                keys.append(candidate)
            if isinstance(candidate, str) and candidate.isdecimal():
                numeric = int(candidate)
                if numeric not in keys:
                    keys.append(numeric)
    return keys


def _number_index(rows, items):
    """Index assignment exercises by the printed number they came from.

    Assembled papers use the blueprint row id as the question number.  Word/PDF
    papers keep the row id sequential while ``exercise.number`` preserves the
    printed number, so lookup must try printed numbers before falling back to
    content matching.
    """
    index = {}
    for item_id, item in items.items():
        row = rows.get(item_id)
        if not row:
            continue
        seen_keys = set()
        for value in (item.get("number"), item.get("number_key"), item.get("numberKey"),
                      item.get("questionKey")):
            if value is None or str(value).strip() == "":
                continue
            for key in (value, str(value)):
                if (type(key), key) in seen_keys:
                    continue
                seen_keys.add((type(key), key))
                index.setdefault(key, []).append((row, item))
    return index


def _lookup_reference(rows, items, question, *, numbered=None):
    """先按题号找发布卷行，找不到再按题干内容回退；返回 (row, item, matched_by)。"""
    if numbered:
        for key in _candidate_keys(question):
            matches = [(row, item) for row, item in numbered.get(key, ())
                       if stems_match(item.get("stem") or "", question.get("content") or "")]
            if len(matches) == 1:
                return matches[0][0], matches[0][1], "number"
    for key in _candidate_keys(question):
        row = rows.get(key)
        item = items.get(key)
        if row and item and stems_match(item.get("stem") or "", question.get("content") or ""):
            return row, item, "number"
    content = question.get("content") or ""
    candidates = []
    for item_id, item in items.items():
        row = rows.get(item_id)
        if not row:
            continue
        if stems_match(item.get("stem") or "", content):
            candidates.append((row, item))
    if len(candidates) == 1:
        return candidates[0][0], candidates[0][1], "content"
    if len(candidates) > 1:
        recognized = normalize_question_type(question.get("type"))
        same_type = [candidate for candidate in candidates
                     if normalize_question_type(candidate[0].get("type")) == recognized]
        if len(same_type) == 1:
            return same_type[0][0], same_type[0][1], "content"
    return None, None, ""


def _stem_similarity(published, recognized):
    expected = _comparable_stem(published or "")
    actual = _comparable_stem(recognized or "")
    if not expected or not actual:
        return 0.0
    if expected == actual or len(expected) >= 12 and expected in actual:
        return 1.0
    return round(SequenceMatcher(None, expected, actual, autojunk=False).ratio(), 3)


def _record_matching(question, *, matched_by, content_match, option_match, type_outcome, adopted):
    ensure_number_fields(question)
    matching = question.setdefault("matching", {})
    matching["number"] = {
        "key": question.get("number_key"),
        "source": question.get("number_source"),
        "trusted": number_trusted(question),
    }
    matching["type"] = {
        "value": adopted,
        "recognized": normalize_question_type(question.get("type")),
        "compat": type_outcome,
    }
    matching["reference"] = {
        "source": "assignment",
        "matched_by": matched_by,
        "content_match": content_match,
        "option_match": option_match,
    }


def apply_assignment_reference(db, practice_id, questions, *, allow_model_fallback=False,
                               model_classifier=None, subject=None):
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
    numbered = _number_index(rows, items)
    matched = 0
    for question in questions:
        if "page_region" in question and question.get("review_reason"):
            continue
        ensure_number_fields(question)
        row, item, matched_by = _lookup_reference(rows, items, question, numbered=numbered)
        if not item or not row:
            question["review_reason_code"] = "reference_mismatch"
            question["review_reason"] = "识别题干与发布试卷未可靠匹配，请核对上传页和题号"
            continue
        content_match = stems_match(item.get("stem") or "", question.get("content") or "")
        type_outcome, adopted_type = type_compatible(question.get("type"), row.get("type"))
        model_confidence = None
        if type_outcome == "type_conflict" and allow_model_fallback:
            guess = ask_model_type(question, model_classifier, subject)
            if guess:
                model_kind, model_confidence, _ = guess
                if model_kind != "未知" and model_confidence >= MODEL_TYPE_CONFIDENCE_THRESHOLD:
                    if model_kind == normalize_question_type(row.get("type")):
                        type_outcome, adopted_type = "type_compatible", model_kind
                    elif model_kind == normalize_question_type(question.get("type")):
                        type_outcome, adopted_type = "type_exact", model_kind
        choices = item.get("choices") or []
        answer = (item.get("answer") or "").strip()
        option_match = None
        ref_kind = normalize_question_type(row.get("type"))
        if ref_kind in ("选择题", "多选题"):
            if answer in choices:
                answer = chr(ord("A") + choices.index(answer))
            original = [{"label": chr(ord("A") + i), "text": choice} for i, choice in enumerate(choices)]
            answer = translate_answer(answer, original, question.get("options"), ref_kind == "多选题")
            option_match = bool(answer)
        decision = decide_match(
            number_match=matched_by == "number",
            type_outcome=type_outcome,
            content_match=content_match,
            option_match=option_match,
            number_trusted_flag=number_trusted(question),
        )
        _record_matching(
            question, matched_by=matched_by, content_match=content_match,
            option_match=option_match, type_outcome=type_outcome, adopted=adopted_type,
        )
        if model_confidence is not None:
            question["matching"]["type"]["model_confidence"] = round(model_confidence, 3)
        question["matching"]["reference"]["stem_similarity"] = _stem_similarity(
            item.get("stem") or "", question.get("content") or ""
        )
        if decision["outcome"] == "needs_review" or decision["outcome"] == "unmatched":
            apply_decision(question, decision)
            code = decision.get("review_reason") or "reference_mismatch"
            question["review_reason_code"] = code
            if code == "type_conflict":
                question["review_reason"] = "识别题型与发布试卷题型不一致，且题干/选项未通过校验，待复核"
            elif code == "option_mismatch":
                question["review_reason"] = "识别选项与发布试卷选项内容未能一致匹配，待复核"
            elif code == "number_shift_suspected":
                question["review_reason"] = "题干与发布试卷一致但题号不一致，疑似题号偏移，待复核"
            else:
                question["review_reason"] = "识别题干与发布试卷未可靠匹配，请核对上传页和题号"
            continue
        question["published_answer"] = answer
        question["score"] = row["score"]
        question["type"] = row["type"]
        question["type_source"] = "reference"
        apply_decision(question, decision)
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
