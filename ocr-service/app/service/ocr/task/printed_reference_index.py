"""Indexed candidate retrieval for verified papers and the global question bank."""
import hashlib
import json
import re
import unicodedata

from sqlalchemy import bindparam, text
from sqlalchemy.exc import ProgrammingError

from app.core.logger import logger
from app.service.ocr.choice_answers import (
    CHOICE_TYPES, option_map, printed_text, relabel_solution_steps, split_stored_question, translate_answer,
)
from app.service.ocr.subject_rules import canonical_subject


def normalized_title(value):
    value = unicodedata.normalize("NFKC", value or "").casefold()
    return re.sub(r"[^\w]+", "", value).replace("_", "")[:200]


def fragment_hashes(question):
    """Use overlapping printed text and option windows as recall keys only."""
    stem, inline_options = split_stored_question(question.get("content"))
    options = question.get("options") or inline_options
    fragments = set()

    def _option_text(option):
        if isinstance(option, str):
            return option
        if isinstance(option, dict):
            return str(option.get("text") or option.get("label") or "")
        return ""

    for value in (stem, *(_option_text(option) for option in options)):
        normalized = re.sub(r"[^\w+=×÷<>^−-]", "", unicodedata.normalize("NFKC", value or "").casefold())
        for size, stride in ((8, 1), (16, 2)):
            fragments.update(normalized[i:i + size] for i in range(0, min(len(normalized) - size + 1, 160), stride))
    return sorted(hashlib.sha256(value.encode()).hexdigest()[:40] for value in fragments)


def missing_index(error):
    return isinstance(error, ProgrammingError) and getattr(error.orig, "args", (None,))[0] == 1146


def add_question_fragments(db, subject, records, *, require_index=False):
    entries = [{"subject": canonical_subject(subject), "fragment": fragment, "question": checksum}
               for checksum, stem in records for fragment in fragment_hashes({"content": stem})]
    if not entries:
        return
    try:
        db.execute(text("""
            INSERT IGNORE INTO t_shared_question_fragment(subject, fragment_hash, content_hash)
            VALUES (:subject, :fragment, :question)
        """), entries)
    except ProgrammingError as error:
        if require_index or not missing_index(error):
            raise
        logger.warning("共享题目片段索引未部署，继续使用精确指纹")


def _candidate_statement(table, key, limit):
    # Table names and limits come from the two static calls below.
    return text(f"""
        SELECT {key} FROM {table}
        WHERE subject=:subject AND fragment_hash IN :fragments
        GROUP BY {key} HAVING COUNT(*) >= 2 ORDER BY COUNT(*) DESC, {key} LIMIT {limit}
    """).bindparams(bindparam("fragments", expanding=True))


def read_paper_candidates(db, subject, title, questions):
    subject = canonical_subject(subject)
    title = normalized_title(title)
    # Sample evenly across the uploaded paper, with a bounded query even for long papers.
    stride = max(1, (len(questions) + 11) // 12)
    keys = {fragment for question in questions[::stride] for fragment in fragment_hashes(question)[::5]}
    titles = db.execute(text("""
        SELECT edition_hash FROM t_printed_paper_reference
        WHERE subject=:subject AND normalized_title=:title ORDER BY edition_hash LIMIT 21
    """), {"subject": subject, "title": title}).scalars().all() if title else []
    fragments = db.execute(_candidate_statement("t_printed_paper_fragment", "edition_hash", 20),
                           {"subject": subject, "fragments": sorted(keys)}).scalars().all() if keys else []
    if not (ids := list(dict.fromkeys([*titles, *fragments]))):
        return []
    stmt = text("""
        SELECT edition_hash, material FROM t_printed_paper_reference WHERE edition_hash IN :ids
    """).bindparams(bindparam("ids", expanding=True))
    return [(row.edition_hash, row.material if isinstance(row.material, dict) else json.loads(row.material))
            for row in db.execute(stmt, {"ids": ids})]


def save_verified_paper(db, subject, title, questions):
    title = normalized_title(title)
    if not title:
        return
    subject = canonical_subject(subject)
    # Identify the edition by print and ordered options. Keep separate rows if published references conflict.
    material = json.dumps(questions, ensure_ascii=False, sort_keys=True, default=str)
    edition = hashlib.sha256(json.dumps([subject, title, material], ensure_ascii=False).encode()).hexdigest()
    db.execute(text("""
        INSERT IGNORE INTO t_printed_paper_reference(edition_hash, subject, normalized_title, material)
        VALUES (:edition, :subject, :title, :material)
    """), {"edition": edition, "subject": subject, "title": title, "material": material})
    entries = [{"subject": subject, "edition": edition, "fragment": fragment}
               for fragment in sorted({key for question in questions.values() for key in fragment_hashes(question)})]
    if entries:
        db.execute(text("""
            INSERT IGNORE INTO t_printed_paper_fragment(subject, fragment_hash, edition_hash)
            VALUES (:subject, :fragment, :edition)
        """), entries)
    return edition


def record_paper_grading_usage(db, practice_id, paper_hash, events, question_count, judged_count, missing_pages):
    editions = {event["edition_hash"] for event in events if event.get("edition_hash")
                and event["result"] in ("edition_matched", "edition_indexed")}
    key = f"edition:{next(iter(editions))}" if len(editions) == 1 else f"upload:{paper_hash}" if paper_hash else None
    if not key:
        return
    try:
        db.execute(text("""
            INSERT INTO t_paper_grading_usage
                (practice_id, paper_key, question_count, judged_count, missing_pages, completed_at)
            VALUES (:practice, :key, :questions, :judged, :missing, NOW())
            ON DUPLICATE KEY UPDATE paper_key=VALUES(paper_key), question_count=VALUES(question_count),
                judged_count=VALUES(judged_count), missing_pages=VALUES(missing_pages), completed_at=VALUES(completed_at)
        """), {"practice": practice_id, "key": key, "questions": question_count,
               "judged": judged_count, "missing": missing_pages})
    except ProgrammingError as error:
        if not missing_index(error):
            raise
        logger.warning("试卷批改次数未记录，检查试卷使用统计迁移")


def find_question_fragments(db, question, subject, *, verify):
    """A fragment hit cannot establish the identity or publish an answer on its own."""
    from app.service.ocr.question_bank import answer_identity, question_hash, reference_details
    from app.service.ocr.task.reuse import needs_same_page

    stem, inline_options = split_stored_question(question.get("content"))
    kind = question.get("type")
    keys = fragment_hashes(question)
    if len(keys) < 2:
        return None, 0
    ids = db.execute(_candidate_statement("t_shared_question_fragment", "content_hash", 12),
                     {"subject": canonical_subject(subject), "fragments": keys}).scalars().all()
    if not ids or not verify or not stem or not kind or kind == "未知" or needs_same_page(question):
        return None, len(ids)
    stmt = text("""
        SELECT content_hash, content, question_type, standard_answer, knowledge_points
        FROM t_question_bank WHERE content_hash IN :ids AND subject=:subject
    """).bindparams(bindparam("ids", expanding=True))
    matches = {}
    current_options = question.get("options") or inline_options
    for row in db.execute(stmt, {"ids": ids, "subject": canonical_subject(subject)}):
        old_stem, old_options = split_stored_question(row.content)
        if (row.question_type != kind or printed_text(stem) != printed_text(old_stem)
                or row.content_hash != question_hash({"content": old_stem, "type": kind, "options": old_options}, subject)):
            continue
        answer = row.standard_answer
        details = reference_details(row.knowledge_points)
        if kind in CHOICE_TYPES:
            before, after = option_map(old_options), option_map(current_options)
            if not before or not after or set(before.values()) != set(after.values()):
                continue
            if answer:
                answer = translate_answer(answer, old_options, current_options, kind == "多选题")
                if details.get("solution_steps"):
                    details["solution_steps"] = relabel_solution_steps(details["solution_steps"], old_options, current_options)
        if answer:
            matches[answer_identity(answer, kind)] = {"standard_answer": answer, **details}
        else:
            return None, len(ids)
    return (next(iter(matches.values())) if len(matches) == 1 else None), len(ids)
