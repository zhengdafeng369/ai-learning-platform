# pylint: skip-file
"""
全局 API Key 鉴权中间件
=====================
通过 BaseHTTPMiddleware 拦截所有请求，统一校验 API Key。

【设计原则】
1. 不改接口代码 —— 所有接口零侵入，加/删鉴权只改配置
2. 开关可控 —— config.api.API_KEY_ENABLED 为 false 时完全放行
3. 白名单放行 —— /health、/docs、/openapi.json 等无需鉴权
4. 时序安全 —— 用 secrets.compare_digest 防时序攻击

【使用方式】
    # main.py
    from app.api.middleware.auth import AuthMiddleware
    app.add_middleware(AuthMiddleware)

    # 客户端请求时带 header
    X-API-Key: <config.api.API_KEY>

【配置】
    .env 里设置：
    API_KEY_ENABLED=true
    API_KEY=your-secret-key-here
"""

import secrets

from fastapi import Request
from fastapi.responses import JSONResponse
from starlette.middleware.base import BaseHTTPMiddleware

from app.core.config import config
from app.core.logger import logger


# ============================================================================
# 公开路径白名单（不需要 API Key）
# ============================================================================
# 值统一维护在 app.core.config.api，这里仅保留别名，兼容既有导入
PUBLIC_PATHS = config.api.PUBLIC_PATHS

# 公开路径前缀（用于匹配静态文件等）
PUBLIC_PATH_PREFIXES = config.api.PUBLIC_PATH_PREFIXES


# ============================================================================
# 鉴权中间件
# ============================================================================
class AuthMiddleware(BaseHTTPMiddleware):
    """
    全局 API Key 鉴权中间件

    请求流程：
        1. 鉴权未启用 → 直接放行
        2. 路径在白名单 → 直接放行
        3. OPTIONS 预检 → 直接放行（CORS 需要）
        4. Header 缺失 X-API-Key → 401
        5. Key 不匹配 → 401
        6. Key 匹配 → 放行
    """

    async def dispatch(self, request: Request, call_next):
        # 1. 鉴权未启用，直接放行（开发环境默认）
        if not config.api.API_KEY_ENABLED:
            return await call_next(request)

        # 2. 公开路径放行
        path = request.url.path
        if self._is_public_path(path):
            return await call_next(request)

        # 3. OPTIONS 预检放行（CORS 预检请求不携带自定义 header）
        if request.method == "OPTIONS":
            return await call_next(request)

        # 4. 读取并校验 API Key
        api_key = request.headers.get("X-API-Key", "")
        expected_key = config.api.API_KEY or ""

        # 配置错误：启用了鉴权但没有配 API_KEY
        if not expected_key:
            logger.error(
                "❌ API_KEY_ENABLED=true 但 API_KEY 为空，拒绝所有请求。"
                "请在 .env 中配置 API_KEY"
            )
            return self._unauthorized("服务器鉴权配置错误", request)

        # 缺 header
        if not api_key:
            logger.warning(
                "🔒 未认证请求: %s %s (缺少 X-API-Key)",
                request.method, path
            )
            return self._unauthorized("缺少 X-API-Key 请求头", request)

        # Key 不匹配（用 compare_digest 防时序攻击）
        if not secrets.compare_digest(api_key.encode("utf-8"), expected_key.encode("utf-8")):
            logger.warning(
                "🔒 未认证请求: %s %s (API Key 不匹配)",
                request.method, path
            )
            return self._unauthorized("API Key 无效", request)

        # 6. 通过
        return await call_next(request)

    # ------------------------------------------------------------------------
    # 内部方法
    # ------------------------------------------------------------------------
    @staticmethod
    def _is_public_path(path: str) -> bool:
        """判断是否为公开路径"""
        if path in PUBLIC_PATHS:
            return True
        return any(path.startswith(prefix) for prefix in PUBLIC_PATH_PREFIXES)

    @staticmethod
    def _unauthorized(message: str, request: Request) -> JSONResponse:
        """
        构造 401 响应

        保持 JSON 格式，方便客户端统一处理（不用区分 HTML 错误页）。
        响应里带上 request_id 之类的字段？目前不需要，保持简洁。
        """
        return JSONResponse(
            status_code=401,
            content={
                "detail": message,
                "path": request.url.path,
                "method": request.method,
            },
            headers={"WWW-Authenticate": "ApiKey"},
        )