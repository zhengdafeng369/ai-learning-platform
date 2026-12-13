# pylint: skip-file
"""
请求日志中间件
=============
为每个请求分配唯一 trace_id，记录方法、路径、状态码、耗时。

【功能】
1. trace_id 生成：优先从 X-Request-Id 头透传（网关/前端可指定），否则生成 12 位随机串
2. 通过 ContextVar 注入，业务日志自动带上 trace_id
3. 响应头回写 X-Trace-Id，客户端可据此关联
4. 按状态码自动选日志级别：5xx=error / 4xx=warning / 其他=info
5. 白名单路径（/health、/docs 等）不记录，避免刷屏

【使用方式】
    # main.py
    from app.api.middleware.request_log import RequestLogMiddleware
    app.add_middleware(RequestLogMiddleware)   # 最后加 = 最外层

【日志示例】
    2026-11-16 01:35:40 [a1b2c3d4e5f6] - ailearn - INFO - [a1b2c3d4e5f6] POST /api/ocr/recognize → 200 (1234.5ms)
"""

import re
import time
import uuid
from typing import Optional

from starlette.middleware.base import BaseHTTPMiddleware
from starlette.requests import Request
from starlette.responses import Response

from app.core.config import config
from app.core.logger import logger, set_trace_id, reset_trace_id


class RequestLogMiddleware(BaseHTTPMiddleware):
    """
    请求日志中间件

    【中间件顺序】
    建议在 main.py 里最后 add_middleware，这样它处于最外层：
    - 能记录所有请求（包括被 Auth 拦截、被 CORS 处理的）
    - OPTIONS 预检也会被记录（这是好事，能看到预检耗时）
    """

    # 这些路径不记录（避免健康检查刷屏），值统一维护在 app.core.config.api
    SKIP_PATHS = config.api.REQUEST_LOG_SKIP_PATHS

    async def dispatch(self, request: Request, call_next):
        # ----------------------------------------------------------
        # 1. 生成/提取 trace_id
        # ----------------------------------------------------------
        # 优先从请求头透传（网关、前端可设置），否则生成随机 hex
        supplied_id = request.headers.get("X-Trace-Id") or request.headers.get("X-Request-Id", "")
        # 限制外部追踪编号的字符集，避免日志和响应头混入控制字符。
        trace_id = supplied_id if re.fullmatch(r"[A-Za-z0-9_-]{8,64}", supplied_id) else (
            uuid.uuid4().hex[: config.api.TRACE_ID_LENGTH]
        )
        token = set_trace_id(trace_id)

        start = time.perf_counter()
        status_code = 500
        response: Optional[Response] = None

        try:
            # ----------------------------------------------------------
            # 2. 执行后续中间件 + 路由
            # ----------------------------------------------------------
            response = await call_next(request)
            status_code = response.status_code
            return response

        except Exception:
            # 异常会继续抛给 FastAPI 的全局异常处理器
            # 这里先 logger.exception 记录一次完整堆栈（含 trace_id）
            logger.exception(
                "[%s] %s %s 处理异常",
                trace_id, request.method, request.url.path,
            )
            raise

        finally:
            # ----------------------------------------------------------
            # 3. 记录请求日志（无论成功失败都记）
            # ----------------------------------------------------------
            duration_ms = (time.perf_counter() - start) * 1000
            path = request.url.path

            # 跳过白名单路径的日志
            if path not in self.SKIP_PATHS and not path.startswith("/static/"):
                # 按状态码选级别
                if status_code >= 500:
                    log_fn = logger.error
                elif status_code >= 400:
                    log_fn = logger.warning
                else:
                    log_fn = logger.info

                log_fn(
                    "[%s] %s %s → %d (%.1fms)",
                    trace_id, request.method, path, status_code, duration_ms,
                )

            # ----------------------------------------------------------
            # 4. 响应头回写 X-Trace-Id
            # ----------------------------------------------------------
            if response is not None:
                try:
                    response.headers["X-Trace-Id"] = trace_id
                except Exception:
                    # 某些流式响应可能不允许修改 headers，忽略
                    pass

            # ----------------------------------------------------------
            # 5. 清理 ContextVar，避免污染下一个请求
            # ----------------------------------------------------------
            reset_trace_id(token)


__all__ = ["RequestLogMiddleware"]