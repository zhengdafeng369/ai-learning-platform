"""Index existing shared, verified printed questions after installing the migration."""
import argparse
from collections import defaultdict

from sqlalchemy import text

from app.core import env  # Load the selected environment before opening the database.
from app.db.database import SessionLocal
from app.service.ocr.choice_answers import split_stored_question
from app.service.ocr.question_bank import question_hash
from app.service.ocr.task.printed_reference_index import add_question_fragments


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    cursor, count = 0, 0
    with SessionLocal() as db:
        while True:
            rows = db.execute(text("""
                SELECT id, subject, content_hash, question_type, content
                FROM t_question_bank WHERE id > :cursor ORDER BY id LIMIT 100
            """), {"cursor": cursor}).all()
            if not rows:
                break
            cursor = rows[-1].id
            records = defaultdict(list)
            for row in rows:
                stem, options = split_stored_question(row.content)
                if question_hash({"type": row.question_type, "content": stem, "options": options},
                                 row.subject) == row.content_hash:
                    records[row.subject].append((row.content_hash, row.content))
            if args.apply:
                for subject, questions in records.items():
                    add_question_fragments(db, subject, questions, require_index=True)
            count += sum(map(len, records.values()))
            db.commit()
    print(f"{'已索引' if args.apply else '可索引'}的共享题目：{count}")


if __name__ == "__main__":
    main()
