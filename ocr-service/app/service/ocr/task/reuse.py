"""Identify identical papers and conservatively reuse answer keys within one tenant."""
from collections import Counter
import hashlib
import json
import re

from sqlalchemy import bindparam, text

from app.core.config import config
from app.core.logger import logger
from app.service.ocr.choice_answers import (CHOICE_TYPES, normalize_question_type, option_map, printed_text,
                                            split_stored_question, translate_answer, relabel_solution_steps)


def paper_fingerprint(paths):
    """Hash page bytes in page order, independently of filenames and answer sheets."""
    digest = hashlib.sha256(b"paper-v1")
    try:
        for path in paths:
            digest.update(_page_digest(path))
    except OSError as error:
        logger.warning("试卷指纹读取失败，继续正常识别：%s", type(error).__name__)
        return None
    return digest.hexdigest() if paths else None


def _page_digest(path):
    digest = hashlib.sha256()
    with open(path, "rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.digest()


def remove_duplicate_page_questions(paths, questions, failed_pages):
    """Count each byte-identical page once while keeping its original page indexes."""
    recognized_counts = Counter(question.get("page_index") for question in questions if question.get("content"))
    failed_pages = set(failed_pages)
    # Prefer a successful, more complete reading, with upload order deciding ties.
    page_order = sorted(
        (index for index in range(len(paths)) if recognized_counts[index]),
        key=lambda index: (index + 1 in failed_pages, -recognized_counts[index], index),
    )
    retained_by_digest = {}
    duplicate_pages = {}
    for index in page_order:
        try:
            digest = _page_digest(paths[index])
        except OSError:
            continue
        retained = retained_by_digest.setdefault(digest, index)
        if retained != index:
            duplicate_pages[index] = retained
    events = [
        {"source": "paper_upload", "result": "duplicate_page_skipped",
         "page": index + 1, "retained_page": retained + 1}
        for index, retained in duplicate_pages.items()
    ]
    return [question for question in questions if question.get("page_index") not in duplicate_pages], events


def scope_key(practice):
    if not practice.user_id:
        return None
    return f"tenant:{practice.tenant_id}" if practice.tenant_id else f"user:{practice.user_id}"


def question_fingerprint(question, subject, *, normalize_slot=True, legacy=False):
    """Keep all printed operands, symbols and ordered choices in the signature."""
    def normalize(value):
        return re.sub(r"[ \t]+", " ", str(value or "").strip().replace("\r\n", "\n"))

    stem = normalize(question.get("content"))
    # 先统一题型词表，避免「选择」与「选择题」生成不同复用指纹
    kind = normalize_question_type(question.get("type"))
    if not stem or kind == "未知" or question.get("review_reason"):
        return None
    options = [(normalize(option.get("label")), normalize(option.get("text")))
               for option in (question.get("options") or [])]
    if kind in ("选择题", "单选题", "多选题") and (len(options) < 2 or any(not all(pair) for pair in options)):
        return None
    # 印刷 OCR 可能混入卷面作答。末尾括号中的字母与独立手写识别一致时才归一。
    if normalize_slot and kind in ("选择题", "单选题", "多选题"):
        slot = re.search(r"[（(]\s*([A-H]{0,8})\s*[）)]\s*[。.]?$", stem)
        observed = str(question.get("handwriting_text") or "").strip().upper()
        if slot and (not slot[1] or slot[1] == observed):
            stem = stem[:slot.start()].rstrip() + "()"
    if not legacy:
        if kind in CHOICE_TYPES:
            canonical = option_map(question.get("options"))
            if not canonical:
                return None
            kind = "多选题" if kind == "多选题" else "选择题"
            options = sorted(canonical.values())
        payload = ["question-v2", subject, kind, printed_text(stem), options]
    else:
        payload = ["question-v1", subject, kind, stem, options]
    encoded = json.dumps(payload, ensure_ascii=False, separators=None if legacy else (",", ":"))
    return hashlib.sha256(encoded.encode()).hexdigest()


def needs_same_page(question):
    """Diagrams, tables and external passage references require an identical source page."""
    return bool(question.get("has_figure") or question.get("figure_paths") or question.get("table_expected")
                or question.get("use_figure_description") or question.get("reference_figure_description")
                or re.search(r"如图|下图|上图|图中|附图|见图|如表|下表|上表|表中|阅读|材料|短文|上文|下文|根据.{0,6}图",
                             question.get("content") or ""))


def find_paper(db, practice, paper_hash):
    scope = scope_key(practice)
    if not scope or not paper_hash:
        return False
    return db.execute(text("""
        SELECT 1 FROM t_practice_reuse_index r
        JOIN t_practice p ON p.id=r.practice_id AND COALESCE(p.deleted,0)=0 AND p.status=2
        JOIN t_question q ON q.id=r.question_id AND q.exam_activity_id=p.id AND COALESCE(q.deleted,0)=0
        WHERE r.scope_key=:scope AND r.paper_hash=:paper AND p.id<>:current AND p.subject <=> :subject
          AND (p.tenant_id <=> :tenant) AND (:tenant_active OR p.user_id=:user) LIMIT 1
        """), {"scope": scope, "paper": paper_hash, "current": practice.id, "tenant": practice.tenant_id, "subject": practice.subject,
               "tenant_active": bool(practice.tenant_id), "user": practice.user_id}).first() is not None


def match_questions(db, practice, questions, subject, paper_hash, same_paper):
    """Check exact signatures after OCR, and reject conflicting answer keys."""
    scope = scope_key(practice)
    fingerprints = [question_fingerprint(q, subject) for q in questions]
    # 同时查询旧指纹，让已经入库的同卷和题目继续可用。
    aliases = [list(dict.fromkeys(filter(None, (
        fingerprint, question_fingerprint(q, subject, legacy=True),
        question_fingerprint(q, subject, normalize_slot=False, legacy=True),
    )))) for q, fingerprint in zip(questions, fingerprints)]
    valid = {fingerprint for group in aliases for fingerprint in group}
    if not scope or not valid:
        return {}, fingerprints
    statement = text("""
        SELECT r.question_hash,r.paper_hash,r.question_position,r.practice_id,q.id,q.answer,q.content,q.solution_steps,
               q.knowledge_point_id
        FROM t_practice_reuse_index r
        JOIN t_practice p ON p.id=r.practice_id AND COALESCE(p.deleted,0)=0 AND (p.status=2 OR p.id=:current)
        JOIN t_question q ON q.id=r.question_id AND q.exam_activity_id=p.id AND COALESCE(q.deleted,0)=0
        WHERE r.scope_key=:scope AND r.question_hash IN :hashes
          AND (p.tenant_id <=> :tenant) AND (:tenant_active OR p.user_id=:user)
        ORDER BY q.id DESC
        """).bindparams(bindparam("hashes", expanding=True))
    by_hash = {}
    for row in db.execute(statement, {"scope": scope, "hashes": sorted(valid), "current": practice.id, "tenant": practice.tenant_id,
               "tenant_active": bool(practice.tenant_id), "user": practice.user_id}):
        by_hash.setdefault(row.question_hash, []).append(row)
    matches = {}
    for position, (question, group) in enumerate(zip(questions, aliases)):
        rows = [row for fingerprint in group for row in by_hash.get(fingerprint, [])]
        same = [row for row in rows if same_paper and row.paper_hash == paper_hash
                and row.question_position == position]
        candidates = same if same or needs_same_page(question) else rows
        if not candidates:
            continue
        from types import SimpleNamespace
        kind = normalize_question_type(question.get("type"))
        checked = []
        for row in candidates:
            answer = str(row.answer or "").strip()
            if kind in CHOICE_TYPES:
                _, stored_options = split_stored_question(row.content)
                answer = translate_answer(answer, stored_options, question.get("options"),
                                          kind == "多选题")
            if answer:
                checked.append((row, answer))
        answers = {answer for _, answer in checked}
        if len(answers) != 1:
            continue
        source, answer = checked[0]
        if kind in CHOICE_TYPES and kind != "多选题":
            from app.service.ocr.exact_math import quadratic_root_parameter
            exact = quadratic_root_parameter(question.get("content") or "", question.get("options") or [])
            if exact and exact["standard_answer"] != answer:
                continue
        if question.get("published_answer") and question["published_answer"].strip() != answer:
            continue
        steps = source.solution_steps
        if steps and kind in CHOICE_TYPES:
            _, old_options = split_stored_question(source.content)
            try:
                original_steps = steps if isinstance(steps, list) else json.loads(steps)
                steps = json.dumps(relabel_solution_steps(original_steps, old_options, question["options"]),
                                   ensure_ascii=False) if isinstance(original_steps, list) else None
            except (ValueError, TypeError):
                steps = None
        previous_knowledge = [{"name": item.name, "knowledge_id": str(item.id)} for item in db.execute(text("""
            SELECT k.id, k.name FROM t_question_knowledge qk JOIN t_knowledge_point k ON k.id=qk.knowledge_id
            WHERE qk.question_id=:id ORDER BY qk.is_primary DESC,qk.knowledge_id
            """), {"id": source.id})]
        matches[position] = SimpleNamespace(id=source.id, answer=answer, solution_steps=steps,
                                            knowledge_point_id=source.knowledge_point_id,
                                            same_practice=source.practice_id == practice.id,
                                            previous_knowledge=previous_knowledge)
    return matches, fingerprints


def save_index(db, practice, records, fingerprints, paper_hash):
    scope = scope_key(practice)
    if not scope:
        return
    rows = [{"qid": record[0], "pid": practice.id, "scope": scope, "paper": paper_hash,
             "fingerprint": fingerprints[position], "position": position}
            for position, record in enumerate(records)
            if fingerprints[position] and record[2].get("_reuse_indexable")]
    if rows:
        db.execute(text("""
            INSERT INTO t_practice_reuse_index
                (question_id,practice_id,scope_key,paper_hash,question_hash,question_position)
            VALUES (:qid,:pid,:scope,:paper,:fingerprint,:position)
            """), rows)


def save_usage(db, practice_id, records, same_paper):
    counts = [sum(bool(row[2].get(key)) for row in records)
              for key in ("_reused", "_local_graded", "_ai_graded")]
    db.execute(text("""
        INSERT INTO t_practice_grading_usage
            (practice_id,same_paper,reused_questions,local_questions,ai_questions)
        VALUES (:pid,:paper,:reused,:local,:ai)
        ON DUPLICATE KEY UPDATE same_paper=VALUES(same_paper),reused_questions=VALUES(reused_questions),
            local_questions=VALUES(local_questions),ai_questions=VALUES(ai_questions)
        """), dict(zip(("pid", "paper", "reused", "local", "ai"), (practice_id, same_paper, *counts))))
    logger.info("试卷复用统计 practice_id=%s 同卷=%s 复用=%d 本地判分=%d AI处理=%d",
                practice_id, same_paper, *counts)


_PAPER_FIELDS = {
    "number", "raw_no", "original_number", "number_adjusted", "page_qualified_number", "type", "content", "options",
    "formulas", "use_printed_formulas", "page_index", "page_no", "global_id", "crop_path", "figure_paths", "has_figure",
    "figure_description", "use_figure_description", "table_expected", "unlinked_continuation", "recovered", "review_reason",
    "printed_material_recovered",
    "box", "bbox", "score", "page_region", "recognition_source", "anchor_source",
    "recognition_provider", "recognition_route", "recognition_route_reason",
    "scope_path", "scope_key", "question_key",
}


def paper_snapshot(result, profile="volcengine-cut-v1"):
    """Keep only printed metadata. Student answers and handwriting never enter the cache."""
    if (not result.get("success") or result.get("failed_pages") or not result.get("questions")
            or any(question.get("review_reason") for question in result["questions"])):
        return None
    return json.dumps({
        "success": True,
        "engine": result.get("engine"),
        "profile": profile,
        "questions": [{key: value for key, value in question.items() if key in _PAPER_FIELDS}
                      for question in result["questions"]],
        "scoring_rules": result.get("scoring_rules") or [],
    }, ensure_ascii=False, default=str)


def read_paper_snapshot(db, practice, paper_hash, subject, new_directory, profile="volcengine-cut-v1"):
    """Recreate new practice artifacts locally so deleting an older upload is safe."""
    from pathlib import Path
    from shutil import copyfile, rmtree

    scope = scope_key(practice)
    if not scope or not paper_hash:
        return None
    candidates = db.execute(text("""
        SELECT c.paper_json FROM t_practice_paper_ocr_cache c
        JOIN t_practice p ON p.id=c.practice_id AND p.status=2 AND COALESCE(p.deleted,0)=0
        WHERE c.scope_key=:scope AND c.paper_hash=:paper AND c.subject=:subject AND p.id<>:current
            AND p.tenant_id <=> :tenant AND (:tenant_active OR p.user_id=:user)
        ORDER BY c.practice_id DESC LIMIT 8
        """), {"scope": scope, "paper": paper_hash, "subject": subject, "current": practice.id,
               "tenant": practice.tenant_id, "tenant_active": bool(practice.tenant_id), "user": practice.user_id}).scalars().all()
    crop_root = Path(config.ocr.OCR_CROP_DIR).resolve()
    for raw in candidates:
        directory = None
        try:
            snapshot = json.loads(raw)
            if not isinstance(snapshot, dict) or snapshot.get("profile", "volcengine-cut-v1") != profile:
                continue
            questions = snapshot.get("questions")
            if (snapshot.get("success") is not True or not isinstance(questions, list) or not questions
                    or not all(isinstance(question, dict) for question in questions)):
                continue
            copies = {}

            def copy(source):
                nonlocal directory
                if source not in copies:
                    source_path = Path(source).resolve(strict=True)
                    if not source_path.is_relative_to(crop_root) or not source_path.is_file():
                        raise ValueError("invalid_ocr_crop_path")
                    if directory is None:
                        directory = new_directory()
                    target = directory / f"{len(copies)}_{Path(source).name}"
                    target.parent.mkdir(parents=True, exist_ok=True)
                    copyfile(source_path, target)
                    copies[source] = str(target)
                return copies[source]

            for question in questions:
                if question.get("crop_path"):
                    question["crop_path"] = copy(question["crop_path"])
                question["figure_paths"] = [copy(path) for path in question.get("figure_paths") or []]
            return snapshot
        except (OSError, RuntimeError, TypeError, ValueError, KeyError) as error:
            if directory is not None:
                rmtree(directory, ignore_errors=True)
            logger.warning("原卷识别缓存不可用，跳过该候选：%s", type(error).__name__)
    return None


def save_paper_snapshot(db, practice, paper_hash, subject, snapshot):
    scope = scope_key(practice)
    if scope and paper_hash and snapshot:
        db.execute(text("""
            INSERT INTO t_practice_paper_ocr_cache(practice_id,scope_key,paper_hash,subject,paper_json)
            VALUES (:id,:scope,:paper,:subject,:snapshot)
            ON DUPLICATE KEY UPDATE paper_hash=VALUES(paper_hash),subject=VALUES(subject),paper_json=VALUES(paper_json)
            """), {"id": practice.id, "scope": scope, "paper": paper_hash, "subject": subject, "snapshot": snapshot})
