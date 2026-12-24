"""将共享题库的 v1 指纹重算为 v2（题型先规范化），并重建片段索引。

不传 --apply 只统计，不改数据。
"""
import argparse
import json
from collections import defaultdict

from sqlalchemy import bindparam, text

from app.core import env  # noqa: F401  # 先加载环境，再连接数据库
from app.db.database import SessionLocal
from app.service.ocr.choice_answers import split_stored_question
from app.service.ocr.question_bank import answer_identity, question_hash, reference_details
from app.service.ocr.task.printed_reference_index import add_question_fragments


def _merge_details(current, incoming):
    details = dict(current or {})
    for field in ("solution_steps", "knowledge_points"):
        if not details.get(field) and incoming.get(field):
            details[field] = incoming[field]
    return details


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="真正更新指纹与片段索引")
    args = parser.parse_args()

    with SessionLocal() as db:
        rows = db.execute(text("""
            SELECT id, subject, content_hash, question_type, content, standard_answer,
                   knowledge_points, hit_count
            FROM t_question_bank ORDER BY id
        """)).all()
        unchanged = dropped = 0
        groups = defaultdict(list)
        for row in rows:
            stem, options = split_stored_question(row.content)
            new_hash = question_hash(
                {"type": row.question_type, "content": stem, "options": options}, row.subject
            )
            if not new_hash:
                dropped += 1
                continue
            if new_hash == row.content_hash:
                unchanged += 1
                continue
            groups[new_hash].append(row)
        update_count = sum(len(items) for items in groups.values())
        print(f"总行数={len(rows)} 无需变更={unchanged} 需更新={update_count} "
              f"目标指纹组={len(groups)} 无法重算={dropped}")
        if not args.apply:
            return

        updated = merged = 0
        for new_hash, items in groups.items():
            old_hashes = list(dict.fromkeys(row.content_hash for row in items))
            existing = db.execute(text("""
                SELECT id, content, question_type, standard_answer, knowledge_points, hit_count
                FROM t_question_bank WHERE content_hash=:h
            """), {"h": new_hash}).first()
            if existing is None:
                # 选一条作为目标行（优先有答案、命中多、id 小），先把它迁到新指纹
                target = max(
                    items,
                    key=lambda row: (bool(row.standard_answer), row.hit_count or 0, -row.id),
                )
                db.execute(text("UPDATE t_question_bank SET content_hash=:new WHERE id=:id"),
                           {"new": new_hash, "id": target.id})
                target_id = target.id
                target_content = target.content
                target_type = target.question_type
                target_answer = target.standard_answer
                target_details = reference_details(target.knowledge_points)
                target_hits = target.hit_count or 0
                remaining = [row for row in items if row.id != target.id]
                updated += 1
            else:
                target_id = existing.id
                target_content = existing.content
                target_type = existing.question_type
                target_answer = existing.standard_answer
                target_details = reference_details(existing.knowledge_points)
                target_hits = existing.hit_count or 0
                remaining = items

            for row in remaining:
                # 同指纹旧行合并：答案不一致时按既有规则停用答案，知识点/命中数保留
                if row.standard_answer is None:
                    target_answer = None
                elif target_answer is None:
                    target_answer = row.standard_answer
                elif answer_identity(target_answer, target_type) != answer_identity(row.standard_answer, row.question_type):
                    target_answer = None
                target_details = _merge_details(target_details, reference_details(row.knowledge_points))
                target_hits += row.hit_count or 0
                db.execute(text("DELETE FROM t_question_bank WHERE id=:id"), {"id": row.id})
                merged += 1

            db.execute(text("""
                UPDATE t_question_bank
                SET standard_answer=:answer, knowledge_points=:details, hit_count=:hits
                WHERE id=:id
            """), {
                "answer": target_answer,
                "details": json.dumps(target_details, ensure_ascii=False),
                "hits": target_hits,
                "id": target_id,
            })
            if old_hashes:
                db.execute(
                    text("DELETE FROM t_shared_question_fragment WHERE content_hash IN :hashes")
                    .bindparams(bindparam("hashes", expanding=True)),
                    {"hashes": old_hashes},
                )
            add_question_fragments(db, items[0].subject, [(new_hash, target_content)])
        db.commit()
        print(f"已更新指纹={updated} 已合并删除={merged}")


if __name__ == "__main__":
    main()
