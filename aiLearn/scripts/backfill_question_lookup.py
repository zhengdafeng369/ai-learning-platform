"""Reindex existing completed questions. Without --apply, only count candidates."""

import argparse

from sqlalchemy import text

from app.core import env
from app.db.database import SessionLocal
from app.service.ocr.choice_answers import CHOICE_TYPES, selected_contents, split_stored_question
from app.service.ocr.subject_rules import canonical_subject
from app.service.ocr.task.reuse import needs_same_page, question_fingerprint, scope_key

TYPES = {1: "选择题", 2: "多选题", 3: "判断题", 4: "填空题", 5: "问答题"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    cursor, count = 0, 0
    with SessionLocal() as db:
        while True:
            rows = db.execute(text("""
                SELECT q.id, q.exam_activity_id AS practice_id, q.question_no, q.content,
                       q.type, q.answer, q.figure_paths, p.user_id, p.tenant_id, p.subject,
                       r.paper_hash, r.question_position
                FROM t_question q
                JOIN t_practice p ON p.id=q.exam_activity_id AND p.status=2 AND COALESCE(p.deleted,0)=0
                LEFT JOIN t_practice_reuse_index r ON r.question_id=q.id
                WHERE q.id>:cursor AND q.deleted=0 AND q.answer IS NOT NULL AND q.answer<>''
                  AND EXISTS (
                    SELECT 1 FROM t_student_answer a
                    WHERE a.exam_activity_id=p.id AND a.student_code=p.student_code AND a.question_id=q.id
                      AND a.grade_status IN ('correct','wrong','blank')
                  )
                ORDER BY q.id LIMIT 500
            """), {"cursor": cursor}).fetchall()
            if not rows:
                break
            cursor = rows[-1].id
            updates = []
            for row in rows:
                stem, options = split_stored_question(row.content)
                kind = TYPES.get(row.type)
                question = {"content": stem, "options": options, "type": kind, "figure_paths": row.figure_paths}
                scope = scope_key(row)
                if not scope or not kind or (needs_same_page(question) and not row.paper_hash):
                    continue
                if kind in CHOICE_TYPES and not selected_contents(row.answer, options, kind == "多选题"):
                    continue
                fingerprint = question_fingerprint(question, canonical_subject(row.subject))
                if fingerprint:
                    updates.append({"qid": row.id, "pid": row.practice_id, "scope": scope, "paper": row.paper_hash,
                                    "position": row.question_position if row.question_position is not None else int(row.question_no) - 1,
                                    "hash": fingerprint})
            count += len(updates)
            if args.apply and updates:
                db.execute(text("""
                    INSERT INTO t_practice_reuse_index
                        (question_id,practice_id,scope_key,paper_hash,question_hash,question_position)
                    VALUES (:qid,:pid,:scope,:paper,:hash,:position)
                    ON DUPLICATE KEY UPDATE question_hash=VALUES(question_hash)
                """), updates)
                db.commit()
    print(f"{'已重建索引' if args.apply else '可重建索引'}：{count} 道题")


if __name__ == "__main__":
    main()
