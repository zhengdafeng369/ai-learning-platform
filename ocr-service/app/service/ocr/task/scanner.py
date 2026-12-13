# app/service/ocr/task/scanner.py
"""TaskScanner 调度类：扫描、认领、分发、清理。"""
import asyncio
import threading
from time import monotonic, time
from uuid import uuid4
from typing import Optional

from sqlalchemy import bindparam, text

from app.db.database import SessionLocal
from app.core.config import config
from app.core.logger import logger, reset_trace_id, set_trace_id
from .constants import (
    SCAN_INTERVAL, MAX_CONCURRENT_TASKS, MAX_RETRY_COUNT,
    PROCESSING_TIMEOUT_MINUTES, TaskStatus,
)
from .pipeline import process_task_sync


class TaskScanner:
    def __init__(self):
        self.semaphore = asyncio.Semaphore(MAX_CONCURRENT_TASKS)
        self.running = False
        self._last_successful_scan = None
        self._running_tasks: set = set()
        self._cleanup_task: Optional[asyncio.Task] = None
        self._wake: Optional[asyncio.Event] = None

    async def start(self):
        self.running = True
        self._last_successful_scan = None
        wake = self._wake = asyncio.Event()
        logger.info("=" * 60)
        logger.info("🚀 定时任务扫描器启动")
        logger.info("   扫描间隔: %d 秒 | 并发: %d | 最大重试: %d | 超时: %d 分钟",
                    SCAN_INTERVAL, MAX_CONCURRENT_TASKS,
                    MAX_RETRY_COUNT, PROCESSING_TIMEOUT_MINUTES)
        logger.info("=" * 60)

        # 启动时立即回收所有崩溃前残留的"批改中"任务，避免前端长时间卡在"批改中"
        await asyncio.to_thread(self._recover_processing_on_startup)

        self._cleanup_task = asyncio.create_task(self._cleanup_loop())
        logger.info("🧹 文件清理任务已启动（每 %d 小时清理一次）",
                    config.task.CLEANUP_INTERVAL_HOURS)

        while self.running:
            try:
                await self._scan_and_process()
                self._last_successful_scan = monotonic()
            except Exception as e:
                self._last_successful_scan = None
                logger.exception("扫描器异常: %s", e)
            if self.running:
                try:
                    await asyncio.wait_for(wake.wait(), timeout=SCAN_INTERVAL)
                except asyncio.TimeoutError:
                    pass

        if self._cleanup_task and not self._cleanup_task.done():
            self._cleanup_task.cancel()
            try:
                await self._cleanup_task
            except asyncio.CancelledError:
                pass

        if self._running_tasks:
            logger.info("⏳ 等待 %d 个在跑任务结束...", len(self._running_tasks))
            await asyncio.gather(*self._running_tasks, return_exceptions=True)

    @property
    def ready(self):
        last_scan = self._last_successful_scan
        return self.running and last_scan is not None and monotonic() - last_scan <= max(30, SCAN_INTERVAL * 3)

    def stop(self):
        self.running = False
        if self._wake is not None:
            self._wake.set()
        logger.info("🛑 扫描器已停止")

    async def _cleanup_loop(self):
        await asyncio.sleep(config.task.CLEANUP_START_DELAY_SECONDS)
        while self.running:
            try:
                await asyncio.to_thread(self._cleanup_files)
            except asyncio.CancelledError:
                raise
            except Exception as e:
                logger.exception("文件清理失败: %s", e)
            await asyncio.sleep(config.task.CLEANUP_INTERVAL_HOURS * 3600)

    @staticmethod
    def _cleanup_files():
        from pathlib import Path
        from app.core.file_util import cleanup_old_files
        total = 0
        # 清理目录与保留天数全部来自配置
        days = config.task.FILE_CLEANUP_RETENTION_DAYS
        for directory in (str(config.upload.UPLOAD_DIR), config.ocr.TEMP_DIR):
            try:
                total += cleanup_old_files(directory, days=days)
            except Exception as e:
                logger.warning("清理 %s 失败: %s", directory, e)
        crops_root = Path(config.alibaba_cloud.OCR_CROP_DIR)
        if crops_root.is_dir():
            for subdir in crops_root.iterdir():
                if subdir.is_symlink() or not subdir.is_dir():
                    continue
                try:
                    total += cleanup_old_files(
                        str(subdir),
                        days=config.task.CROP_CLEANUP_RETENTION_DAYS,
                    )
                except Exception as e:
                    logger.warning("清理 %s 失败: %s", subdir, e)
            cutoff = time() - config.task.CROP_CLEANUP_RETENTION_DAYS * 86400
            for subdir in crops_root.iterdir():
                if subdir.is_symlink() or not subdir.is_dir():
                    continue
                try:
                    # pathlib.Path.stat 的 follow_symlinks 参数在 Python 3.9 不可用；
                    # 前面已排除符号链接，使用 lstat 兼容当前运行时并保留安全语义。
                    if subdir.lstat().st_mtime < cutoff:
                        subdir.rmdir()
                except OSError:
                    pass
        if total:
            logger.info("🧹 文件清理完成: 共删除 %d 个文件", total)

    async def _scan_and_process(self):
        available = MAX_CONCURRENT_TASKS - len(self._running_tasks)
        claimed = await asyncio.to_thread(self._claim_tasks, available)
        if not self.running:
            if claimed:
                await asyncio.to_thread(self._return_claims, claimed)
            return
        for pid, claim in claimed:
            task = asyncio.create_task(self._process_task(pid, claim))
            self._running_tasks.add(task)
            task.add_done_callback(self._running_tasks.discard)

    def _recover_processing_on_startup(self):
        """服务启动时回收所有残留的 PROCESSING 任务（崩溃前未完成）。"""
        db = SessionLocal()
        try:
            rows = db.execute(text("""
                SELECT id FROM t_practice
                WHERE status=:processing AND COALESCE(deleted,0)=0
                ORDER BY id LIMIT 200
            """), {"processing": TaskStatus.PROCESSING}).scalars().all()
            if not rows:
                return
            db.execute(text("""
                UPDATE t_practice
                SET status=:failed, error_msg='服务重启，批改中断',
                    grading_claim=NULL, grading_heartbeat_at=NULL, update_time=NOW()
                WHERE id IN :ids
            """).bindparams(bindparam("ids", expanding=True)),
                {"ids": rows, "failed": TaskStatus.FAILED})
            db.commit()
            logger.warning("启动回收：将 %d 个残留批改中任务标记为失败: %s", len(rows), rows)
        except Exception as e:
            db.rollback()
            logger.exception("启动回收任务失败: %s", e)
        finally:
            db.close()

    def _claim_tasks(self, available):
        db = SessionLocal()
        claimed = []
        try:
            # A missing settlement migration must stop claims before any OCR calls.
            db.execute(text("SELECT practice_id FROM v_practice_grading_chargeable LIMIT 0"))
            expired = db.execute(text("""
                SELECT id FROM t_practice
                WHERE status=:processing
                  AND COALESCE(grading_heartbeat_at, update_time) < TIMESTAMPADD(MINUTE, -:timeout, NOW())
                ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED
            """), {"processing": TaskStatus.PROCESSING, "timeout": PROCESSING_TIMEOUT_MINUTES}).scalars().all()
            if expired:
                params = {"ids": expired, "pending": TaskStatus.PENDING, "failed": TaskStatus.FAILED,
                          "max_retries": MAX_RETRY_COUNT}
                db.execute(text("""
                    UPDATE t_practice
                    SET status=CASE WHEN COALESCE(retry_count,0)>=:max_retries THEN :failed ELSE :pending END,
                        retry_count=COALESCE(retry_count,0)+1, error_msg='批改执行超时',
                        grading_claim=NULL, grading_heartbeat_at=NULL, update_time=NOW()
                    WHERE id IN :ids
                """).bindparams(bindparam("ids", expanding=True)), params)
                db.execute(text("""
                    UPDATE t_question_recognition_feedback f JOIN t_practice p ON p.id=f.practice_id
                    SET f.pending=FALSE, f.outcome='undetermined', f.version=f.version+1
                    WHERE p.id IN :ids AND p.status=:failed AND f.pending=TRUE
                """).bindparams(bindparam("ids", expanding=True)), params)
                db.execute(text("""
                    UPDATE t_package_usage u JOIN t_practice p ON p.id=u.practice_id
                    SET u.state='RELEASED'
                    WHERE p.id IN :ids AND p.status=:failed
                      AND u.feature='GRADING' AND u.state='RESERVED'
                """).bindparams(bindparam("ids", expanding=True)), params)
                logger.warning("回收了 %d 个超时批改任务", len(expired))
            db.commit()

            if available <= 0 or not self.running:
                return claimed
            rows = db.execute(
                text("""
                    SELECT id FROM t_practice
                    WHERE status = :s AND (deleted = 0 OR deleted IS NULL)
                    ORDER BY create_time ASC
                    LIMIT :limit
                    FOR UPDATE SKIP LOCKED
                """),
                {"s": TaskStatus.PENDING, "limit": available},
            ).fetchall()
            if rows:
                ids = [r.id for r in rows]
                batch = []
                for rid in ids:
                    claim = uuid4().hex
                    db.execute(text("""
                        UPDATE t_practice SET status=:proc, grading_claim=:claim, grading_heartbeat_at=NOW(),
                            update_time=NOW() WHERE id=:id
                        """), {"proc": TaskStatus.PROCESSING, "id": rid, "claim": claim})
                    batch.append((rid, claim))
                if not self.running:
                    db.rollback()
                    return claimed
                db.commit()
                if not self.running:
                    self._return_claims(batch, db)
                    return claimed
                claimed = batch
                logger.info("📋 认领 %d 个任务: %s", len(ids), ids)
        except Exception:
            db.rollback()
            raise
        finally:
            db.close()

        return claimed

    @staticmethod
    def _return_claims(claimed, db=None):
        if db is None:
            with SessionLocal() as session:
                TaskScanner._return_claims(claimed, session)
            return
        db.execute(text("""
            UPDATE t_practice SET status=:pending, grading_claim=NULL, grading_heartbeat_at=NULL,
                update_time=NOW()
            WHERE id=:id AND status=:processing AND grading_claim=:claim
        """), [{"id": pid, "claim": claim, "pending": TaskStatus.PENDING,
                 "processing": TaskStatus.PROCESSING} for pid, claim in claimed])
        db.commit()

    @staticmethod
    def _refresh_claim(practice_id, claim):
        with SessionLocal.begin() as db:
            return db.execute(text("""
                UPDATE t_practice SET grading_heartbeat_at=NOW(), update_time=update_time
                WHERE id=:id AND status=:status AND grading_claim=:claim
                """), {"id": practice_id, "status": TaskStatus.PROCESSING, "claim": claim}).rowcount

    async def _heartbeat(self, practice_id, claim):
        while True:
            await asyncio.sleep(max(1, min(30, PROCESSING_TIMEOUT_MINUTES * 20)))
            try:
                if not await asyncio.to_thread(self._refresh_claim, practice_id, claim):
                    return
            except Exception:
                logger.exception("批改心跳更新失败，practice_id=%d", practice_id)

    async def _process_task(self, practice_id: int, claim: str):
        async with self.semaphore:
            # 队列任务独立于 HTTP 请求，以练习编号关联扫描、重跑及下游线程日志。
            token = set_trace_id(f"practice-{practice_id}")
            heartbeat = asyncio.create_task(self._heartbeat(practice_id, claim))
            try:
                await asyncio.to_thread(process_task_sync, practice_id, claim)
            except Exception:
                logger.exception("批改任务未正常退出，practice_id=%d", practice_id)
            finally:
                heartbeat.cancel()
                reset_trace_id(token)


# ---------------------------------------------------------------------------
# 单例
# ---------------------------------------------------------------------------
_scanner: Optional[TaskScanner] = None
_scanner_lock = threading.Lock()


def get_scanner() -> TaskScanner:
    global _scanner
    if _scanner is None:
        with _scanner_lock:
            if _scanner is None:
                _scanner = TaskScanner()
    return _scanner
