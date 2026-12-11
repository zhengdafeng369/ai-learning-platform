# pylint: skip-file
# ↑ 项目统一：跳过静态检查

"""
全局异常处理器
=============
从 main.py 拆出，统一注册两类异常处理器：

    1. StarletteHTTPException —— 保留原状态码与 detail，统一 JSON 结构
    2. Exception             —— 兜底，写日志 + 返回通用消息

【为什么挂在 Starlette 的父类上】
fastapi.HTTPException 是 starlette.exceptions.HTTPException 的子类，
注册父类后一个 handler 能同时捕获：
    - 业务代码 raise 的 fastapi.HTTPException
    - Starlette 内部抛的 404 / 405 等

【统一响应结构】
所有错误都返回 {detail, path, method}，前端只需一套解析逻辑。
"""

# ============================================================
# 第三方库导入
# ============================================================
from fastapi.responses import JSONResponse  # 可自定义 status_code 的 JSON 响应
from starlette.exceptions import HTTPException as StarletteHTTPException  # 框架 HTTP 异常的父类
from starlette.requests import Request  # 请求对象，仅用于类型标注与取 path/method

# ============================================================
# 项目内部导入
# ============================================================
from app.core.config import config  # 需要 DEBUG / IS_PRODUCTION 决定是否暴露异常细节
from app.core.logger import logger as app_logger  # 项目统一日志器


def register_exception_handlers(app):  # 入参是 FastAPI 实例；无返回值
    """
    把所有全局异常处理器注册到 FastAPI 应用实例上

    参数：
        app：FastAPI 实例（由 create_app 创建）

    说明：
        处理器定义在函数内部，闭包捕获 app 但互不干扰；
        这样调用方只需一行 register_exception_handlers(app)。
    """

    @app.exception_handler(StarletteHTTPException)  # 注册 HTTP 异常处理器，覆盖所有 4xx（含框架内部 404/405）
    async def http_exception_handler(request: Request, exc: StarletteHTTPException):  # 异步处理器，签名由 FastAPI 约定
        """HTTPException 处理器：保持原状态码和 detail，统一 JSON 格式"""
        # 取出异常自带响应头（如 401 的 WWW-Authenticate）；getattr 兜底防止某些异常没有 headers 属性
        headers = getattr(exc, "headers", None) or {}  # 原响应头，缺省用空字典
        return JSONResponse(  # 返回统一结构的 JSON
            status_code=exc.status_code,  # 保持原状态码，不改变语义
            content={  # 统一响应体，前端只需一套解析逻辑
                "detail": exc.detail,  # 业务/框架给出的具体原因
                "path": request.url.path,  # 回显请求路径，便于前端排查
                "method": request.method,  # 回显请求方法
            },  # content 结束
            headers=headers,  # 透传原响应头（如 WWW-Authenticate）
        )  # JSONResponse 构造结束

    @app.exception_handler(Exception)  # 兜底处理器：捕获所有未被上面 handler 处理的异常
    async def unhandled_exception_handler(request: Request, exc: Exception):  # 异步兜底处理器
        """兜底处理器：所有未捕获的异常，写日志 + 返回通用消息"""
        # exception 级别会自动打印完整堆栈，便于线上定位
        app_logger.exception(  # exception 级别自动附堆栈
            "未捕获异常: %s %s → %s: %s",  # 日志模板：方法 路径 → 异常类型: 消息
            request.method, request.url.path, type(exc).__name__, exc,  # 方法/路径/异常类型/异常消息
        )  # 日志记录结束
        if config.DEBUG and not config.IS_PRODUCTION:  # 仅开发环境暴露异常细节
            # 仅开发环境暴露异常细节，方便调试
            detail = "%s: %s" % (type(exc).__name__, exc)  # 暴露异常类型与消息
        else:  # 生产环境
            # 生产环境不能泄露内部实现细节（可能包含 SQL、路径、密钥片段）
            detail = "服务器内部错误，请稍后重试"  # 通用文案

        return JSONResponse(  # 统一 500 响应
            status_code=500,  # 未预期异常固定 500
            content={  # 响应体
                "detail": detail,  # 按环境区分详略
                "path": request.url.path,  # 回显路径
                "method": request.method,  # 回显方法
            },  # content 结束
        )  # JSONResponse 构造结束
