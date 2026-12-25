"""独立答题卡页码/题号对齐与作答校验。"""
from __future__ import annotations

from collections import Counter
import re
from typing import Dict, List

from app.core.logger import logger
from app.service.ocr.choice_answers import CHOICE_TYPES, normalize_question_type, option_map
from app.service.ocr.question_matching import (
    ensure_number_fields,
    normalize_number,
    parse_sub_numbers,
    validate_answer_shape,
)


def match_answers(questions: List[dict], answer_text: str | List[str], *, targets=None) -> List[dict]:
    targets = questions if targets is None else targets
    answer_text = answer_text or ""
    pages = [answer_text] if isinstance(answer_text, str) else answer_text
    # 兼容 14. / 14、/ 14) 等大题号；无分隔符的 14（1） / 14-1 才解析为小问键。
    # 14. (1) 仍归属大题 14，保留整段小问作答（既有答题卡版式依赖此行为）。
    pattern = re.compile(
        r"(?:^|\n)[^\S\n]*(?:(\d{1,3})[^\S\n]*(?:[.．](?!\d)|[、)）])[^\S\n]*"
        r"|(\d{1,3})[^\S\n]*(?:[（(]\s*(\d{1,2})\s*[)）]|[-－—][^\S\n]*(\d{1,2})))"
    )
    page_number = r"第\s*\d+\s*页(?:\s*[/／]\s*共?\s*\d+\s*页)?|共\s*\d+\s*页"
    page_header = re.compile(
        page_number + r"|[\w（）()·\s]{0,40}(?:答题卡|答题纸|学校|中学|小学|学院)"
        r"|(?:学校|班级|姓名|考号|准考证号|座位号)\s*[:：]\s*[\w－-]{0,20}"
    )
    page_footer = re.compile(r"(?:\n[^\S\n]*(?:" + page_number + r")[^\S\n]*)+\Z")
    answer_parts: Dict[str, List[str]] = {}
    answer_pages: Dict[str, List[int]] = {}
    uncertain_boundaries = set()
    previous_last = None
    for page_index, page in enumerate(pages, start=1):
        if not page.strip():
            if previous_last:
                uncertain_boundaries.add(previous_last)
            continue
        page = page_footer.sub("", page.rstrip())
        matches = list(pattern.finditer(page))
        leading = page[:matches[0].start()] if matches else page
        if previous_last and any(line.strip() and not page_header.fullmatch(line.strip())
                                 for line in leading.splitlines()):
            uncertain_boundaries.add(previous_last)
        for index, match in enumerate(matches):
            end = matches[index + 1].start() if index + 1 < len(matches) else len(page)
            main = match.group(1) or match.group(2)
            sub = match.group(3) or match.group(4)
            qno = normalize_number(f"{main}-{sub}" if sub else main)["key"]
            answer_parts.setdefault(qno, []).append(page[match.end():end].strip())
            answer_pages.setdefault(qno, []).append(page_index)
        if matches:
            last = matches[-1]
            last_main = last.group(1) or last.group(2)
            last_sub = last.group(3) or last.group(4)
            previous_last = normalize_number(f"{last_main}-{last_sub}" if last_sub else last_main)["key"]
        else:
            previous_last = None

    for question in questions:
        ensure_number_fields(question)

    def number(question):
        ensure_number_fields(question)
        return question.get("question_key") or question["number_key"]

    question_counts = Counter(number(question) for question in questions)
    legacy_counts = Counter(ensure_number_fields(question)["number_key"] for question in questions)
    for question in targets:
        qno = number(question)
        legacy_key = ensure_number_fields(question)["number_key"]
        granularity = "main"
        fragments = answer_parts.get(qno, ())
        fragment_pages = answer_pages.get(qno, [])
        legacy_ambiguous = False
        if not fragments and qno != legacy_key:
            # 全局连续题号的答题卡兼容：仅当裸题号在试卷中唯一时才能映射到分层题。
            if legacy_counts[legacy_key] == 1:
                fragments = answer_parts.get(legacy_key, ())
                fragment_pages = answer_pages.get(legacy_key, [])
            elif legacy_key in answer_parts:
                legacy_ambiguous = True
        # 答题卡按小问作答（14-1、14-2）而试题只保留大题时，按小问顺序汇总为大题整段
        if not fragments:
            sub_prefixes = [qno + "-"]
            if qno != legacy_key and legacy_counts[legacy_key] == 1:
                sub_prefixes.append(legacy_key + "-")
            sub_keys = sorted(
                (key for key in answer_parts if any(key.startswith(prefix) for prefix in sub_prefixes)),
                key=lambda key: [int(part) for part in key.split("-")[1:] if part.isdigit()],
            )
            if sub_keys:
                fragments = tuple(text for key in sub_keys for text in answer_parts.get(key, ()))
                fragment_pages = [page for key in sub_keys for page in answer_pages.get(key, [])]
                granularity = "sub_questions"
        sub_answers = {}
        if granularity == "sub_questions":
            sub_answers = {key: answer_parts.get(key, []) for key in sub_keys}
        question["answer_sheet_matched"] = False
        question["answer_sheet_confirmed_blank"] = False
        question.pop("answer_sheet_ambiguous", None)
        reason = "number_not_found"
        boundary = qno in uncertain_boundaries or legacy_key in uncertain_boundaries
        if (question.get("page_qualified_number") or boundary or legacy_ambiguous
                or (granularity != "sub_questions" and len(fragments) > 1)
                or (fragments and (question_counts[qno] != 1 or question.get("number_adjusted")))):
            reason = ("cross_page_boundary" if boundary else
                      "duplicate_card_number" if len(fragments) > 1 and granularity != "sub_questions"
                      else "paper_number_conflict")
            question["student_answer"] = None
            question["answer_unconfirmed"] = True
            question["answer_sheet_ambiguous"] = True
            question["ocr_diagnostic"] = ("答题卡跨页作答边界未确认" if boundary
                                           else "答题卡或试题题号存在重号或定位冲突，无法确认对应作答")
            if len(fragments) > 1 and granularity != "sub_questions":
                page_labels = "、".join(str(index) for index in dict.fromkeys(fragment_pages))
                question["ocr_diagnostic"] += f"（答题卡第 {page_labels} 页出现重复题号）"
        elif fragments and fragments[0]:
            reason = "unique_number_match"
            question["student_answer"] = "\n".join(fragments) if granularity == "sub_questions" else fragments[0]
            question["answer_sheet_matched"] = True
        else:
            question["student_answer"] = None
            question["answer_sheet_confirmed_blank"] = bool(fragments)
            if fragments:
                reason = "blank_at_number"
        question["answer_sheet_match"] = {
            "outcome": reason, "card_pages": fragment_pages, "fragment_count": len(fragments),
            "granularity": granularity,
        }
        if sub_answers:
            question["answer_sheet_match"]["sub_question_answers"] = sub_answers
        logger.info("答题卡匹配 question=%s card_pages=%s fragments=%d outcome=%s",
                    qno if qno.isdecimal() else "-", fragment_pages, len(fragments), reason)
    matched_count = sum(1 for q in questions if q.get("student_answer"))
    logger.info("答案匹配完成: %d/%d 道题有学生答案", matched_count, len(questions))
    return questions


def answer_card_pages(result, page_count):
    pages = result.get("answer_pages")
    if isinstance(pages, list) and len(pages) == page_count and all(isinstance(page, str) for page in pages):
        return pages
    if page_count == 1:
        return [result.get("answer_text") or result.get("text") or ""]
    return []


def apply_answer_card(questions, pages, provider, *, targets=None):
    targets = questions if targets is None else targets
    match_answers(questions, pages, targets=targets)
    for question in targets:
        answer = question["student_answer"] or ""
        kind = normalize_question_type(question.get("type"))
        if answer and kind in CHOICE_TYPES:
            compact, shape_error = validate_answer_shape(kind, answer)
            labels = option_map(question.get("options"))
            if shape_error or (compact and labels and not set(compact) <= labels.keys()):
                answer = ""
                question["answer_sheet_matched"] = False
                question["answer_sheet_match"]["outcome"] = shape_error or "invalid_choice_response"
                question["ocr_diagnostic"] = "答题卡选择题标记无法确认"
            else:
                answer = compact
        elif answer and kind == "判断题":
            _, shape_error = validate_answer_shape(kind, answer)
            if shape_error:
                answer = ""
                question["answer_sheet_matched"] = False
                question["answer_sheet_match"]["outcome"] = shape_error
                question["ocr_diagnostic"] = "答题卡判断题标记无法确认"
        question["student_answer"] = question["handwriting_text"] = answer
        confirmed_blank = bool(question.get("answer_sheet_confirmed_blank"))
        question["answer_unconfirmed"] = not (answer or confirmed_blank)
        question["handwriting_status"] = "ok" if answer or confirmed_blank else "unreadable"
        if answer or confirmed_blank:
            question["handwriting_source"] = f"{provider}:answer_sheet"
        else:
            question.pop("handwriting_source", None)
            question.setdefault("ocr_diagnostic", "答题卡未匹配到可靠作答")
