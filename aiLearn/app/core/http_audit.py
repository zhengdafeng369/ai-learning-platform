"""Outbound HTTP metadata without headers, URLs or payloads."""
from time import monotonic
from uuid import uuid4

from app.core.logger import logger


def audited_http(operation, send, *args, **kwargs):
    # 作用：为每次实际发送分配调用编号，记录响应状态、耗时或异常类型。
    # 目的：关联同一练习的请求及重试，同时排除 URL 参数、凭证、图片和作答。
    call_id = uuid4().hex
    started = monotonic()
    logger.info("外部请求开始 operation=%s call_id=%s", operation, call_id)
    try:
        response = send(*args, **kwargs)
    except Exception as failure:
        logger.warning("外部请求失败 operation=%s call_id=%s elapsed_ms=%d type=%s",
                       operation, call_id, (monotonic() - started) * 1000, type(failure).__name__)
        raise
    logger.info("外部响应收到 operation=%s call_id=%s elapsed_ms=%d http_status=%s",
                operation, call_id, (monotonic() - started) * 1000, getattr(response, "status_code", "-"))
    return response
