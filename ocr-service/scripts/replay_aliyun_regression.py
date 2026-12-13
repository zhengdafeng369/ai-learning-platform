"""Replay the fixed six-page OCR regression in an isolated practice."""
import argparse
import json
from pathlib import Path
from shutil import copy2
from unittest.mock import patch

from sqlalchemy import text

from app.core import env  # Load development configuration before importing the database.
from app.db.database import SessionLocal
from app.service.ocr import runtime_settings
from app.service.ocr.task import pipeline
from app.service.ocr.task.reuse import paper_fingerprint
from app.service.ocr.task.status import set_failed

PAPER_HASH = "51c195093e90ec96723075bbbf75a9fe25a5818ad4bb7e7384da17a374b9f95f"


def create_practice(source_id):
    with SessionLocal.begin() as db:
        photos = db.execute(text("""
            SELECT image_type,file_path,file_name,file_size,sort_order,tenant_id
            FROM t_practice_image WHERE practice_id=:id ORDER BY sort_order,id
        """), {"id": source_id}).mappings().all()
        if len(photos) != 6 or paper_fingerprint([photo["file_path"] for photo in photos]) != PAPER_HASH:
            raise ValueError("练习没有按原顺序包含六页固定回归原图")
        result = db.execute(text("""
            INSERT INTO t_practice (student_code,title,subject,status,user_id,tenant_id)
            SELECT student_code,'六页固定回归',subject,1,user_id,tenant_id
            FROM t_practice WHERE id=:id AND COALESCE(deleted,0)=0
        """), {"id": source_id})
        if result.rowcount != 1:
            raise ValueError("源练习不存在")
        practice_id = result.lastrowid
        folder = Path(photos[0]["file_path"]).parent.parent / f"aliyun-regression-{practice_id}"
        folder.mkdir()
        images = []
        for photo in photos:
            target = folder / Path(photo["file_path"]).name
            copy2(photo["file_path"], target)
            images.append({**photo, "id": practice_id, "file_path": str(target)})
        db.execute(text("""
            INSERT INTO t_practice_image (practice_id,image_type,file_path,file_name,file_size,sort_order,tenant_id)
            VALUES (:id,:image_type,:file_path,:file_name,:file_size,:sort_order,:tenant_id)
        """), images)
        return practice_id


def report(practice_id):
    with SessionLocal() as db:
        params = {"id": practice_id}
        practice = db.execute(text("""
            SELECT status,total_score,student_score,failed_pages,error_msg FROM t_practice WHERE id=:id
        """), params).mappings().one()
        rows = db.execute(text("""
            SELECT q.question_no,q.page_no,q.crop_path,q.score,q.answer,
                   a.student_answer,a.grade_status,a.obtain_score,a.error_reason
            FROM t_question q JOIN t_student_answer a ON a.question_id=q.id
                AND a.exam_activity_id=q.exam_activity_id
            WHERE q.exam_activity_id=:id AND q.deleted=0 ORDER BY q.question_no
        """), params).mappings().all()
    numbers = [row["question_no"] for row in rows]
    return {"practice_id": practice_id, **practice, "complete_numbering": numbers == list(range(1, 24)),
            "questions": [dict(row) for row in rows]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--source-practice", type=int)
    group.add_argument("--report", type=int)
    args = parser.parse_args()
    practice_id = args.report
    if args.source_practice:
        practice_id = create_practice(args.source_practice)
        print(f"TEST_ID={practice_id}", flush=True)
        settings = runtime_settings.RuntimeSettings(paper_provider="aliyun", handwriting_provider="aliyun",
                                                    figure_mode="aliyun", answer_match_ai=False, vision_fallback=True)
        # Limit the override to this process. Failed tests must not enter the shared Baidu queue.
        with patch.object(runtime_settings, "load_runtime_settings", return_value=settings), patch.object(
            pipeline, "retry_or_fail",
            side_effect=lambda db, pid, error, claimed_at=None: set_failed(db, pid, error),
        ):
            pipeline.process_task_sync(practice_id)
    print(json.dumps(report(practice_id), ensure_ascii=False, default=str, indent=2))


if __name__ == "__main__":
    main()
