# pylint: skip-file
# ↑ 项目统一：跳过静态检查

"""
中间件注册
=========
从 main.py 拆出，集中管理中间件的加载与顺序。

【顺序固定，不可调换（决策 D-09）】
Starlette 中间件是"后进先出"：先 add 的在最内层，最后 add 的在最外层。

    add 顺序：Auth → CORS → BodySizeLimit → RequestLog
    请求顺序：RequestLog → BodySizeLimit → CORS → Auth → 路由

这样安排的原因：
    - RequestLog 在最外层，能记录所有请求（包括被 BodySizeLimit/Auth 拦截的）
    - BodySizeLimit 在 CORS 外层，超大 body 直接 413，不走 CORS 处理
    - Auth 在最内层，鉴权失败时仍能经过 CORS（错误响应带 CORS 头）

【降级策略】
鉴权和请求体限制为启动必需。
"""

# ============================================================
# 第三方库导入
# ============================================================
from fastapi.middleware.cors import CORSMiddleware  # Starlette 官方 CORS 中间件

# ============================================================
# 项目内部导入
# ============================================================
from app.api.middleware.body_size_limit import BodySizeLimitMiddleware
from app.core.config import config  # 读取 ALLOWED_ORIGINS / API_KEY_ENABLED 等配置
from app.core.logger import logger as app_logger  # 项目统一日志器


def register_middlewares(app):  # 入参是 FastAPI 实例；无返回值
    """
    按 D-09 约定的顺序注册全部中间件

    参数：
        app：FastAPI 实例（由 create_app 创建）
    """

    from app.api.middleware.auth import AuthMiddleware

    if config.IS_PRODUCTION and (not config.api.API_KEY_ENABLED or not config.api.API_KEY.strip()):
        raise RuntimeError("生产环境必须启用 API Key 鉴权并配置密钥")

    app.add_middleware(AuthMiddleware)
    app_logger.info("全局 API Key 鉴权启用状态：%s", config.api.API_KEY_ENABLED)

    # 2. CORS（位于 Auth 外层）
    _origins = config.api.ALLOWED_ORIGINS or []  # None 统一转空列表，避免后续判断出错
    # 浏览器规范：通配符 "*" 与 credentials=True 互斥，同时配置会导致浏览器拒绝响应
    _allow_credentials = _origins != ["*"]  # 通配符时关闭凭证

    if not _origins:  # 完全没配来源
        app_logger.warning("⚠️ CORS 允许来源为空（生产环境需配置 ALLOWED_ORIGINS）")  # 跨域会被全部拒绝
    elif _origins == ["*"]:  # 通配所有来源（开发模式默认）
        app_logger.info("CORS: 允许所有来源（开发模式），credentials=False")  # 开发模式
    else:  # 白名单模式
        app_logger.info("CORS: 允许 %d 个来源，credentials=True", len(_origins))  # 白名单模式

    app.add_middleware(  # 注册 CORS：位于 Auth 外层，保证鉴权失败的错误响应也带 CORS 头
        CORSMiddleware,  # Starlette 官方实现
        allow_origins=_origins,  # 允许的来源白名单
        allow_credentials=_allow_credentials,  # 是否允许携带 cookie/凭证
        allow_methods=["*"],  # 允许所有 HTTP 方法（含 OPTIONS 预检）
        allow_headers=["*"],  # 允许所有请求头（含自定义 X-API-Key）
    )  # add_middleware 调用结束

    # 3. 请求体限制在 CORS 外层。
    app.add_middleware(BodySizeLimitMiddleware)

    # 4. 请求日志（最后 add，位于最外层，能记录所有请求）
    try:  # 日志中间件依赖最少，但仍做防御性导入
        from app.api.middleware.request_log import RequestLogMiddleware  # 自定义中间件：记录方法/路径/耗时/状态码
        app.add_middleware(RequestLogMiddleware)  # 最后 add → 最外层，被 BodySizeLimit/Auth 拦截的请求也能记录
        app_logger.info("📊 请求日志中间件已启用")  # 状态日志
    except Exception as e:  # 注册失败
        app_logger.warning("⚠️ 请求日志中间件加载失败: %s", e)  # 降级：无请求日志
