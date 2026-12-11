"""批改任务状态和总分汇总。

逐题写入与最终状态由同一数据库事务提交。分值不齐或与原卷总分不符时保留待核信息。
"""
from typing import Optional
from decimal import Decimal
from sqlalchemy import text
from app.core.logger import logger
from .constants import TaskStatus, MAX_RETRY_COUNT


class StaleGradingClaim(Exception):
    """The active claim changed while this worker was processing."""


def lock_active_claim(db, practice):
    row = db.execute(text("""
        SELECT status, grading_claim, update_time FROM t_practice WHERE id=:id FOR UPDATE
        """), {"id": practice.id}).first()
    claim = getattr(practice, "grading_claim", None)
    if (not row or row.status != TaskStatus.PROCESSING or row.grading_claim != claim
            or (claim is None and row.update_time != practice.update_time)):
        raise StaleGradingClaim()


def set_completed(db, practice_id: int, correct: int, wrong: int, blank: int = 0,
                  failed_pages: Optional[list] = None, declared_total=None, *, failure_reason=None):
    fp = ",".join(str(p) for p in failed_pages) if failed_pages else None
    summary = db.execute(text("""
        SELECT COUNT(*) AS question_count,
               CASE WHEN COUNT(q.score) = COUNT(*) THEN SUM(q.score) END AS maximum
        FROM t_question q
        WHERE q.exam_activity_id = :id AND q.deleted = 0
    """), {"id": practice_id}).one()
    printed_total = Decimal(declared_total) if declared_total is not None else None
    mismatch = printed_total is not None and summary.maximum != printed_total
    if mismatch:
        logger.warning("practice_id=%d 原卷满分 %s 与识别题目合计 %s 不一致",
                       practice_id, printed_total, summary.maximum)
    unresolved = max(0, summary.question_count - correct - wrong - blank)
    completion_note = None
    if not failure_reason and (unresolved or failed_pages):
        parts = []
        if unresolved:
            parts.append(f"{unresolved} 题暂无法判定")
        if failed_pages:
            parts.append(f"{len(failed_pages)} 页未完整识别")
        completion_note = "部分完成，" + "，".join(parts)
    db.execute(
        text("""
             UPDATE t_practice
             SET status        = :s,
                 student_score = NULL,
                 correct_count = :cc,
                 wrong_count   = :wc,
                 blank_count   = :bc,
                 failed_pages  = :fp,
                 total_score   = :total,
                 rerun_question_id = NULL,
                 error_msg     = :error,
                 grading_claim = NULL,
                 grading_heartbeat_at = NULL,
                 graded_before = 1,
                 finish_time   = COALESCE(finish_time, NOW()),
                 update_time   = NOW()
             WHERE id = :id
             """),
        {"s": TaskStatus.FAILED if failure_reason else TaskStatus.COMPLETED, "error": failure_reason or completion_note,
         "cc": correct, "wc": wrong, "bc": blank, "fp": fp, "total": printed_total if printed_total is not None else (summary.maximum if not failed_pages else None), "id": practice_id},
    )
    reservation = db.execute(text("""
        SELECT id,state FROM t_package_usage
        WHERE practice_id=:id AND feature='GRADING' AND state IN ('RESERVED','DONE')
        ORDER BY (state='DONE') DESC,created_at DESC,id DESC LIMIT 1 FOR UPDATE
    """), {"id": practice_id}).first()
    if reservation and reservation.state == "RESERVED":
        eligible = db.execute(text("""
            SELECT 1 FROM v_practice_grading_chargeable WHERE practice_id=:id
        """), {"id": practice_id}).first()
        if eligible:
            db.execute(text("UPDATE t_package_usage SET state='DONE' WHERE id=:id"),
                       {"id": reservation.id})
    release_grading_reservation(db, practice_id)
    db.commit()
    logger.info(
        "✅ practice_id=%d 完成，得分=%s，正确=%d，错误=%d，未作答=%d",
        practice_id, summary.awarded, correct, wrong, blank,
    )


def release_grading_reservation(db, practice_id):
    db.execute(text("""
        UPDATE t_package_usage SET state='RELEASED'
        WHERE practice_id=:id AND feature='GRADING' AND state='RESERVED'
    """), {"id": practice_id})


def set_failed(db, practice_id: int, error_msg: str):
    db.execute(
        text("UPDATE t_practice SET status = :s, error_msg = :e, grading_claim=NULL, grading_heartbeat_at=NULL, update_time = NOW() WHERE id = :id"),
        {"s": TaskStatus.FAILED, "e": error_msg[:500], "id": practice_id},
    )
    release_grading_reservation(db, practice_id)
    db.commit()
    logger.error("❌ practice_id=%d 标记失败: %s", practice_id, error_msg[:200])


def retry_or_fail(db, practice_id: int, error_msg: str, claimed_at=None, *, claim=None, retryable=True):
    task = db.execute(
        text("SELECT retry_count, status, rerun_question_id, update_time, grading_claim FROM t_practice WHERE id = :id FOR UPDATE"), {"id": practice_id}
    ).fetchone()
    if not task or task.status != TaskStatus.PROCESSING or (task.grading_claim != claim) or (claim is None and claimed_at is not None and task.update_time != claimed_at):
        db.rollback()
        return
    if retryable and (task.retry_count or 0) < MAX_RETRY_COUNT:
        db.execute(
            text("""
                 UPDATE t_practice
                 SET status        = :s,
                     retry_count   = COALESCE(retry_count,0) + 1,
                     grading_claim = NULL,
                     grading_heartbeat_at = NULL,
                     error_msg     = :e,
                     update_time   = NOW()
                 WHERE id = :id
                 """),
            {"s": TaskStatus.PENDING, "e": error_msg[:500], "id": practice_id},
        )
        db.commit()
        logger.warning("🔄 practice_id=%d 重试 %d/%d",
                       practice_id, (task.retry_count or 0) + 1, MAX_RETRY_COUNT)
    else:
        if task.rerun_question_id:
            db.execute(text("""
                UPDATE t_question_recognition_feedback SET version=version+1,pending=FALSE,outcome='undetermined'
                WHERE practice_id=:id AND question_id=:qid AND pending=TRUE
            """), {"id": practice_id, "qid": task.rerun_question_id})
        set_failed(db, practice_id, error_msg)


def cleanup_existing_questions(db, practice_id: int, keep_questions: bool = False):
    """
    清理旧数据。
    keep_questions=True 时，只清理学生答题记录，保留 t_question（用于复用题库标准答案）
    keep_questions=False 时，清理该试卷下所有题目、答题记录及知识点关联表
    """
    # 1. 永远清理学生作答记录
    ans_deleted = db.execute(
        text("DELETE FROM t_student_answer WHERE exam_activity_id = :eid"),
        {"eid": practice_id},
    ).rowcount

    # 2. 如果不需要保留题库，则连带题目和知识点关联一起删掉
    if not keep_questions:
        db.execute(text("DELETE FROM t_question_recognition_feedback WHERE practice_id=:id"), {"id": practice_id})
        db.execute(text("DELETE FROM t_practice_reuse_index WHERE practice_id=:id"), {"id": practice_id})
        db.execute(text("""
            DELETE FROM t_question_knowledge
            WHERE question_id IN (SELECT id FROM t_question WHERE exam_activity_id = :eid)
        """), {"eid": practice_id})
        q_deleted = db.execute(
            text("DELETE FROM t_question WHERE exam_activity_id = :eid"),
            {"eid": practice_id},
        ).rowcount
        if ans_deleted or q_deleted:
            logger.warning("🧹 practice_id=%d 清理旧数据: 答案 %d 条, 题目 %d 条",
                           practice_id, ans_deleted, q_deleted)
    else:
        if ans_deleted:
            logger.info("🧹 practice_id=%d 保留了标准答案，仅清理旧的学生作答记录 %d 条",
                        practice_id, ans_deleted)
