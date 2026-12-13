# app/service/ocr/task/token_usage.py
"""Token 用量收集与落库。

【为什么独立成模块】
大模型 token 消耗发生在多个环节（批改 / 答题卡复核 /
通义千问视觉），且都在 ThreadPoolExecutor 的 worker 线程里执行。
用一个线程安全的收集器把分散的用量汇总起来，再统一落库到 t_token_usage，
避免每个调用点各自开 DB 会话。

【归属问题】
inner 线程池（批改 5 并发、OCR 3 并发）不会继承 thread-local，所以不能靠
threading.local 传递 practice_id；这里改为把收集器对象显式传进每个服务，
worker 线程共享同一个收集器实例（内部加锁保证线程安全）。
"""
import threading
from typing import Any, Dict, List, Optional

from sqlalchemy import text

from app.core.logger import logger


class TokenUsageCollector:
    """线程安全的 token 用量收集器，绑定一个 practice_id。"""

    def __init__(self, practice_id: int):
        self.practice_id = practice_id
        self.vision_account_blocked = False
        self.qwen_web_error = None
        self.qwen_web_blocker = None
        self._records: List[Dict[str, Any]] = []
        self._lock = threading.Lock()

    def add(self, stage: str, model: str,
            prompt_tokens: int = 0, completion_tokens: int = 0,
            total_tokens: int = 0) -> None:
        """追加一条 token 用量记录。None 一律归一化为 0。"""
        with self._lock:
            self._records.append({
                "stage": stage or "unknown",
                "model": model or "",
                "prompt_tokens": int(prompt_tokens or 0),
                "completion_tokens": int(completion_tokens or 0),
                "total_tokens": int(total_tokens or (prompt_tokens or 0) + (completion_tokens or 0)),
            })

    def records(self) -> List[Dict[str, Any]]:
        """返回记录快照（拷贝，避免外部修改）。"""
        with self._lock:
            return list(self._records)

    def total(self) -> int:
        with self._lock:
            return sum(r["total_tokens"] for r in self._records)

    def __bool__(self) -> bool:
        with self._lock:
            return bool(self._records)


def flush_token_usage(db, collector: Optional[TokenUsageCollector]) -> int:
    """把收集到的 token 用量写入 t_token_usage，并独立事务提交。

    独立提交的原因：即使主处理流程失败回滚，已真实消耗的 token 也要落库，
    否则失败重试的成本无法核算。调用方在失败分支（rollback 之后）也应调用本函数。

    Returns:
        写入的记录条数。
    """
    if not collector:
        return 0
    records = collector.records()
    if not records:
        return 0

    for r in records:
        db.execute(
            text("""
                INSERT INTO t_token_usage
                (practice_id, stage, model, prompt_tokens, completion_tokens, total_tokens, create_time)
                VALUES (:pid, :stage, :model, :pt, :ct, :tt, NOW())
            """),
            {
                "pid": collector.practice_id,
                "stage": r["stage"],
                "model": r["model"],
                "pt": r["prompt_tokens"],
                "ct": r["completion_tokens"],
                "tt": r["total_tokens"],
            },
        )
    db.commit()
    logger.info(
        "💰 practice_id=%d 记录 token 用量 %d 条，合计 %d tokens",
        collector.practice_id, len(records), collector.total(),
    )
    return len(records)
