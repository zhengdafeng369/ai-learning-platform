# pylint: skip-file
"""
日志管理模块
===========
功能：
    - 配置应用日志系统
    - 记录应用运行时的各种事件
    - 支持日志级别、按日期轮转
    - 支持请求上下文 trace_id（每个请求分配唯一 ID，业务日志自动带上）

【trace_id 使用方式】
    from app.core.logger import get_trace_id
    logger.info("当前请求 trace_id=%s", get_trace_id())

    # 或者直接用 logger.info，日志格式里会自动带 trace_id
    logger.info("业务日志")   # 输出: 2026-11-16 01:35:40 [abc123def456] - ailearn - INFO - 业务日志

【与 root logger 的关系】
本模块创建的 `ailearn` logger 会主动关闭 `propagate`，
避免日志向上传播到 root logger 被重复打印。
请不要在项目里再调用 `logging.basicConfig()`。
"""

# ============================================================
# 标准库导入
# ============================================================
import contextvars
import json
import logging
import os
import sys
import traceback
from datetime import datetime
from logging.handlers import TimedRotatingFileHandler
from typing import Optional

from app.core.config import config


# ============================================================================
# trace_id 上下文
# ============================================================================
# ContextVar 是协程安全的：每个 asyncio Task 有独立的副本
# 默认值 "-" 表示"不在请求上下文中"（如启动时日志）
_trace_id_var: contextvars.ContextVar = contextvars.ContextVar("trace_id", default="-")


def set_trace_id(trace_id: str):
    """
    设置当前上下文的 trace_id（由 RequestLogMiddleware 调用）

    用法：
        token = _trace_id_var.set(trace_id)
        try:
            ...
        finally:
            _trace_id_var.reset(token)   # 恢复，避免污染下一个请求
    """
    return _trace_id_var.set(trace_id)


def get_trace_id() -> str:
    """获取当前上下文的 trace_id，不在请求上下文中时返回 '-'"""
    return _trace_id_var.get()


def reset_trace_id(token) -> None:
    """恢复 trace_id 到 set 之前的状态（配合 set_trace_id 的 token 使用）"""
    _trace_id_var.reset(token)


def submit_with_trace(pool, action, *args, **kwargs):
    """提交 OCR 子任务，并用独立的 ContextVar 副本关联发起请求的日志。"""
    return pool.submit(contextvars.copy_context().run, action, *args, **kwargs)


class TraceIdFilter(logging.Filter):
    """把当前 trace_id 注入到每条日志的 record，供 FORMAT 使用"""

    def filter(self, record):
        record.trace_id = _trace_id_var.get()
        return True


class JsonLogFormatter(logging.Formatter):
    """将日志事件编码为一行 JSON，便于按请求编号、模块和级别检索。"""

    def format(self, record):
        event = {
            "timestamp": self.formatTime(record, self.datefmt),
            "trace_id": getattr(record, "trace_id", "-"),
            "logger": record.name,
            "level": record.levelname,
            "message": record.getMessage(),
        }
        if record.exc_info:
            event["exception"] = self.formatException(record.exc_info)
        return json.dumps(event, ensure_ascii=False)


# ============================================================================
# 日志配置常量（统一从 app.core.config 读取，值在 .env 中维护）
# ============================================================================
LOG_DIR = config.log.LOG_DIR
os.makedirs(LOG_DIR, exist_ok=True)

# 日志文件基准路径（按日期轮转）
LOG_FILE = config.log.LOG_FILE

# 日志格式：时间 [trace_id] - 模块名 - 级别 - 消息
LOG_FORMAT = config.log.FORMAT

DATE_FORMAT = config.log.DATE_FORMAT

# 字符串级别（DEBUG/INFO/...）转 logging 常量，非法值兜底 INFO
LOG_LEVEL = getattr(logging, str(config.log.LEVEL).upper(), logging.INFO)

# 保留的历史日志文件数量（每天一个，7 表示保留最近 7 天）
BACKUP_COUNT = config.log.BACKUP_COUNT


# ============================================================================
# 配置根日志记录器
# ============================================================================
def setup_logger(
    name: str = "ailearn",
    level: int = LOG_LEVEL,
    log_file: Optional[str] = None,
    enable_console: bool = True,
    enable_file: bool = True,
    use_stderr: bool = False,
) -> logging.Logger:
    """
    配置应用日志系统（幂等，可重复调用）

    Args:
        name: 日志记录器名称
        level: 日志级别
        log_file: 日志文件路径（None 使用默认 logs/app.log）
        enable_console: 是否输出到控制台
        enable_file: 是否输出到文件
        use_stderr: 控制台输出走 stderr 而非 stdout

    Returns:
        配置好的 logger
    """
    logger = logging.getLogger(name)
    logger.setLevel(level)

    # 关键：关闭向上传播，避免被 root logger 的 handler 重复打印
    logger.propagate = False

    # 幂等：已配过 handler 就直接返回，不重复添加
    if logger.handlers:
        return logger

    formatter = (JsonLogFormatter(datefmt=DATE_FORMAT) if LOG_FORMAT.strip().lower() == "json"
                 else logging.Formatter(LOG_FORMAT, DATE_FORMAT))
    trace_filter = TraceIdFilter()

    # ----------------------------------------------------------
    # 控制台处理器
    # ----------------------------------------------------------
    if enable_console:
        stream = sys.stderr if use_stderr else sys.stdout
        console_handler = logging.StreamHandler(stream)
        console_handler.setLevel(level)
        console_handler.setFormatter(formatter)
        console_handler.addFilter(trace_filter)   # ← 注入 trace_id
        logger.addHandler(console_handler)

    # ----------------------------------------------------------
    # 文件处理器（按日期轮转）
    # ----------------------------------------------------------
    if enable_file:
        file_path = log_file or LOG_FILE
        parent = os.path.dirname(file_path)
        if parent:
            os.makedirs(parent, exist_ok=True)

        file_handler = TimedRotatingFileHandler(
            file_path,
            when="midnight",
            interval=1,
            backupCount=BACKUP_COUNT,
            encoding="utf-8",
        )
        file_handler.suffix = "%Y-%m-%d"
        file_handler.setLevel(level)
        file_handler.setFormatter(formatter)
        file_handler.addFilter(trace_filter)      # ← 注入 trace_id
        logger.addHandler(file_handler)

    return logger


# ============================================================================
# 全局 logger
# ============================================================================
logger = setup_logger()


# ============================================================================
# 便捷函数
# ============================================================================
def debug(msg: str, *args, **kwargs):
    logger.debug(msg, *args, **kwargs)


def info(msg: str, *args, **kwargs):
    logger.info(msg, *args, **kwargs)


def warning(msg: str, *args, **kwargs):
    logger.warning(msg, *args, **kwargs)


def error(msg: str, *args, **kwargs):
    logger.error(msg, *args, **kwargs)


def critical(msg: str, *args, **kwargs):
    logger.critical(msg, *args, **kwargs)


def exception(msg: str, *args, **kwargs):
    logger.exception(msg, *args, **kwargs)


def log_with_traceback(msg: str, exc: Exception = None):
    """记录错误日志并附带完整堆栈"""
    if exc is not None:
        logger.error(msg, exc_info=exc)
    else:
        logger.error(msg, exc_info=True)


# ============================================================================
# 日志级别动态调整
# ============================================================================
_NOISY_LOGGERS = config.log.NOISY_LOGGERS


def set_log_level(level: int):
    """动态调整日志级别"""
    logger.setLevel(level)
    for handler in logger.handlers:
        handler.setLevel(level)

    if level <= logging.DEBUG:
        for noisy in _NOISY_LOGGERS:
            logging.getLogger(noisy).setLevel(logging.WARNING)

    logger.info("日志级别已调整为: %s", logging.getLevelName(level))


def enable_debug():
    set_log_level(logging.DEBUG)


def disable_debug():
    set_log_level(logging.INFO)


# ============================================================================
# 模块导出
# ============================================================================
__all__ = [
    "logger",
    "setup_logger",
    "set_trace_id",
    "get_trace_id",
    "reset_trace_id",
    "TraceIdFilter",
    "debug",
    "info",
    "warning",
    "error",
    "critical",
    "exception",
    "log_with_traceback",
    "set_log_level",
    "enable_debug",
    "disable_debug",
]