# pylint: skip-file
# ↑ 项目统一：跳过静态检查（本模块大量延迟导入 + 动态注册，静态检查会误报）

"""
FastAPI 应用组装
===============
从 main.py 拆出，负责"创建应用 + 装配"：

    1. lifespan      —— 启动/关闭时的资源管理（扫描器、DB 连接池）
    2. create_app()  —— 创建 FastAPI 实例、注册异常处理器/中间件/路由

【分层原则】
main.py 只做进程引导（环境变量、自检、uvicorn），
本模块只关心"应用长什么样"，不关心"进程怎么起"。

【装配顺序为什么是这个顺序】
    1) 先建 FastAPI 实例（后面所有注册都挂在它上面）
    2) 加载 OCR 路由并写入 app.state（健康检查要读它，必须先有值）
    3) 注册异常处理器（越早越好，保证装配期之后的异常都有统一格式）
    4) 注册中间件（add 顺序决定执行顺序，详见 middleware/setup.py）
    5) 最后挂路由（路由必须在中间件之后，否则中间件包不住它们）
"""

# ============================================================
# 标准库导入
# ============================================================
import asyncio  # 标准库：事件循环相关，用于 create_task / wait_for
from contextlib import asynccontextmanager  # 标准库：把生成器函数变成"异步上下文管理器"，FastAPI 用它做启动/关闭钩子

# ============================================================
# 第三方库导入
# ============================================================
from fastapi import FastAPI  # FastAPI 应用类，create_app() 的返回值类型

# ============================================================
# 项目内部导入
# ============================================================
from app.api.exception_handlers import register_exception_handlers  # 全局异常处理器注册函数
from app.api.middleware.setup import register_middlewares  # 中间件注册函数（内部保证 D-09 顺序）
from app.api.routes import system_api  # 系统级路由模块（根路径 + 健康检查），提供 router 对象
from app.core.config import config  # 全局配置：ENV/DEBUG/API_PREFIX/IS_PRODUCTION 等
from app.core.logger import logger as app_logger  # 项目统一日志器，重命名避免与标准库 logging 重名
from app.db.database import engine  # SQLAlchemy 引擎（连接池）；lifespan 关闭时要 dispose 它


# ============================================================================
# 生命周期：启动准备 + 优雅关闭
# ============================================================================
@asynccontextmanager  # 装饰后 lifespan 可被 FastAPI 识别为"启动 → yield → 关闭"三段式钩子
async def lifespan(app):  # 异步生成器：yield 之前是启动逻辑，yield 之后是关闭逻辑
    """
    启动：启动定时任务扫描器
    关闭：停止扫描器 + 释放 DB 连接池

    【为什么用 lifespan 而不是 @app.on_event】
    on_event 在较新 FastAPI 中已废弃；lifespan 把启动/关闭写在一个函数里，
    能保证"启动失败也不用执行关闭逻辑"（yield 之前的异常不会走到 yield 之后）。
    """
    # ---------- 启动 ----------
    scanner_task = None  # 后台扫描任务句柄；保持 None 表示"没启动过"，关闭时据此跳过
    scanner = None  # 扫描器对象本身；调用 stop() 需要它，和 task 分开保存
    if engine.dialect.name == "sqlite":  # 通过方言名判断数据库类型，避免直接比较 URL 字符串
        # SQLite 场景下扫描任务无意义（多为本地跑非 DB 功能）
        app_logger.warning("⚠️ SQLite 仅用于非 DB 功能验证，跳过定时任务扫描器")  # 只提示，不启动后台任务
    else:  # MySQL 等真实数据库才启动扫描器
        try:  # 扫描器会拉起 OCR/模型等重依赖，启动失败不应导致整个应用起不来
            from app.service.ocr import get_scanner  # 延迟导入：把重依赖的加载推迟到启动阶段，加快模块导入
            scanner = get_scanner()  # 获取扫描器单例（内部是长循环）
            # 放到事件循环后台执行，不阻塞启动
            scanner_task = asyncio.create_task(scanner.start())  # create_task 让协程立刻排队执行，但不 await，所以启动不被阻塞
            app_logger.info("✅ 定时任务扫描器已启动")  # 启动成功日志
        except Exception as e:  # 捕获所有异常（含导入失败、初始化失败）
            app_logger.exception("❌ 定时任务扫描器启动失败: %s", e)  # exception 会附带完整堆栈，便于定位

    app.state.scanner = scanner
    app.state.scanner_task = scanner_task

    yield  # ---------- 应用运行中 ----------  # 执行到 yield 表示"启动完成"，FastAPI 开始接收请求；关闭时从这里恢复执行

    # ---------- 关闭 ----------
    app.state.scanner_task = None
    app_logger.info("🛑 正在关闭应用...")  # 进入优雅关闭流程

    if scanner is not None and scanner_task is not None:  # 两个都非空才说明扫描器确实启动过
        app_logger.info("   停止定时任务扫描器...")  # 关闭打点，便于观察耗时
        scanner.stop()  # 先置内部停止标志，让扫描循环"自然退出"，避免直接 kill 掉正在处理的批次
        try:  # 等待任务自然退出，但要设置超时上限
            # 最多等 60 秒，给正在处理的批次留时间
            await asyncio.wait_for(scanner_task, timeout=60)  # wait_for 会超时抛 TimeoutError，防止关闭过程永久挂住
        except asyncio.TimeoutError:  # 60 秒都没退出，说明卡住了
            app_logger.warning("   ⚠️ 等待扫描器退出超时，强制取消")  # 记录后强制取消
            scanner_task.cancel()  # 请求取消任务（不是立刻生效）
            try:  # cancel 之后必须 await，取消动作才会真正完成
                await scanner_task  # cancel 后必须 await 才会真正完成取消动作
            except asyncio.CancelledError:  # 被取消的任务会抛这个异常
                pass  # 被取消的任务会抛 CancelledError，这是预期行为，吞掉即可
        except asyncio.CancelledError:  # 外部（如 uvicorn 关闭）取消了这次等待
            pass  # 外部（如 uvicorn 关闭）已经取消了这个等待，视为正常

    try:  # 释放连接池；即便失败也不能影响进程退出
        engine.dispose()  # 关闭池内所有连接，避免进程退出后数据库侧残留连接
        app_logger.info("   ✅ 数据库连接池已释放")  # 成功日志
    except Exception as e:  # dispose 异常不应阻断退出
        app_logger.warning("   ⚠️ 释放数据库连接池失败: %s", e)  # 仅告警

    app_logger.info("✅ 应用已关闭")  # 关闭流程结束标记，便于日志检索


# ============================================================================
# OCR 路由加载
# ============================================================================
def _load_ocr_api():  # 返回 ocr_api 模块或 None，绝不抛异常
    """
    导入 OCR 业务路由；失败只降级（缺 SDK 不应拖垮整个进程）

    【为什么不在模块顶层 import】
    ocr_api 会连带导入 OCRService → paddle/cv2 等重依赖，
    顶层导入会让"只想要健康检查"的场景也被迫加载模型依赖；
    放进函数后可以按需调用，失败也只返回 None。
    """
    try:  # 导入可能因缺依赖、cv2 冲突等失败
        from app.api.routes import ocr_api  # 业务路由模块，内部有 router 实例
        return ocr_api  # 成功则返回模块对象
    except Exception as exc:  # 捕获所有异常，不向上抛
        app_logger.warning("OCR 路由模块导入失败: %s", exc)  # 记录原因，方便排查缺哪个包
        return None  # 明确返回 None，调用方据此跳过注册


# ============================================================================
# 应用工厂
# ============================================================================
def create_app() -> FastAPI:  # 工厂函数：每次调用都返回一个装配好的全新应用实例
    """
    创建并装配 FastAPI 应用实例

    返回：
        FastAPI 实例（main.py 中赋值给 app，供 "main:app" 引用）
    """
    # 生产环境一律关闭 debug，避免泄露堆栈
    effective_debug = config.DEBUG and not config.IS_PRODUCTION  # 最终生效值：生产环境恒为 False
    if config.IS_PRODUCTION and config.DEBUG:  # 检测"生产却开 DEBUG"的危险组合
        app_logger.warning("⚠️ 生产环境检测到 DEBUG=True，已强制关闭")  # 明确告知已纠正

    app = FastAPI(  # 创建应用实例
        title="智能教务管理--定制化学习",  # 文档标题（/docs 页面显示）
        description="提供图片预处理、本地OCR及大模型兜底服务",  # 文档描述
        version="1.0.0",  # 版本号，写入 OpenAPI
        debug=effective_debug,  # 使用上面算出的安全值
        # 生产环境关闭文档与 schema，减少暴露面
        docs_url="/docs" if not config.IS_PRODUCTION else None,  # 生产不暴露 Swagger UI
        redoc_url="/redoc" if not config.IS_PRODUCTION else None,  # 生产不暴露 ReDoc
        openapi_url="/openapi.json" if not config.IS_PRODUCTION else None,  # 生产不暴露接口结构
        lifespan=lifespan,  # 挂载生命周期钩子
    )  # 应用实例创建完成

    # OCR 路由状态写入 app.state，供 /health/ready 判断核心业务是否可用
    app.state.ocr_api = _load_ocr_api()  # 用 app.state 而非模块全局变量，避免与 system_api 形成循环导入

    # ---------- 全局异常处理器 ----------
    register_exception_handlers(app)  # 注册 HTTPException + 兜底 Exception 两个处理器

    # ---------- 中间件（顺序见 setup.py，决策 D-09） ----------
    register_middlewares(app)  # 内部按 Auth→CORS→BodySizeLimit→RequestLog 的顺序 add

    # ---------- 注册路由 ----------
    if app.state.ocr_api is not None:  # 只有路由模块成功导入才注册
        app.include_router(  # 把业务路由挂到应用上
            app.state.ocr_api.router,  # 业务路由对象
            prefix=config.api.API_PREFIX + "/ocr",  # 统一前缀，如 /api/ocr
            tags=["OCR识别"],  # OpenAPI 分组标签
        )  # 业务路由注册完成
    else:  # 导入失败时明确告警，避免"服务起来了但接口 404"难以排查
        app_logger.warning("OCR 路由未注册（ocr_api=None）")  # 明确告警

    # 根路径 + 健康检查（无前缀）
    app.include_router(system_api.router)  # 系统端点保持根路径，便于 K8s/监控直接访问

    return app  # 返回装配完成的应用
