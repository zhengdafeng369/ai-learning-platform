"""Reconcile printed question numbers across uploaded pages."""
from collections import defaultdict
import re

from app.service.ocr.choice_answers import CHOICE_TYPES, option_map, printed_text

_QUALIFIED_ID = re.compile(r"page_question_p([1-9]\d*)_q([1-9]\d{0,2})")
_CONTINUATION = re.compile(r"续见下页|下页续|续下页|转下页|见下页续|接下页")


def original_number_for_page(number, page, global_id):
    identity = _QUALIFIED_ID.fullmatch(global_id or "")
    if identity and int(identity[1]) == page and page * 1000 + int(identity[2]) == number:
        return int(identity[2])
    return number


def _complete(question):
    content = (question.get("content") or "").strip()
    return bool(content and not _CONTINUATION.search(content) and not question.get("printed_material_unconfirmed")
                and not question.get("unlinked_continuation")
                and (question.get("type") not in CHOICE_TYPES or option_map(question.get("options"))))


def _same_question(first, second):
    if not (_complete(first) and _complete(second)):
        return False
    if any(q.get("has_figure") or q.get("figure_paths") or q.get("table_expected") for q in (first, second)):
        return False
    if printed_text(first["content"]) != printed_text(second["content"]):
        return False
    if first.get("type") != second.get("type"):
        return False
    if first.get("options") and not option_map(first["options"]):
        return False
    if second.get("options") and not option_map(second["options"]):
        return False
    if option_map(first.get("options")) != option_map(second.get("options")):
        return False
    answers = [printed_text(q.get("student_answer") or q.get("handwriting_text")) for q in (first, second)]
    return not all(answers) or answers[0] == answers[1]


def _quality(question):
    return (_complete(question), bool(question.get("content")), not bool(question.get("review_reason")),
            bool(question.get("crop_path")), bool(question.get("student_answer") or question.get("handwriting_text")))


def merge_page_questions(questions):
    groups = defaultdict(list)
    for question in questions:
        groups[str(question["number"])].append(question)

    merged = {}
    for number, group in groups.items():
        by_page = defaultdict(list)
        for question in group:
            by_page[question.get("page_index", 0)].append(question)

        # 同一页同一题号的多条记录：取 content 最长的那条（Seed 切题可能把同一题拆成多段）
        deduped_by_page = {}
        for page_idx, page_group in by_page.items():
            best = max(page_group, key=lambda q: len(q.get("content") or ""))
            deduped_by_page[page_idx] = best

        candidates = list(deduped_by_page.values())
        complete = []
        for question in candidates:
            if not _complete(question):
                continue
            same = next((idx for idx, prior in enumerate(complete) if _same_question(prior, question)), None)
            if same is None:
                complete.append(question)
            elif _quality(question) > _quality(complete[same]):
                complete[same] = question
        if len(complete) < 2 or not number.isdecimal() or not 1 <= int(number) <= 999:
            merged[number] = max(candidates, key=_quality)
            continue
        for question in complete:
            page = question["page_index"] + 1
            original = int(number)
            qualified = str(page * 1000 + original)
            merged[qualified] = {
                **question, "number": qualified, "original_number": number, "number_adjusted": True,
                "page_qualified_number": True, "global_id": f"page_question_p{page}_q{original}",
            }
    return merged
