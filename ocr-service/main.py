# pylint: skip-file
"""
智能图片处理系统 - FastAPI 应用入口点
==================================
本文件只负责"进程引导"，具体实现已拆分到各模块：

    app/core/startup.py            启动自检（DB 探活、配置校验、安全打印）
    app/core/lifespan.py           （已并入 app/app.py）生命周期
    app/app.py                     创建 FastAPI 实例 + 装配
    app/api/exception_handlers.py  全局异常处理器
    app/api/middleware/setup.py    中间件注册（顺序固定，决策 D-09）
    app/api/routes/system_api.py   根路径 + 健康检查

【启动顺序】
    1. 设置 paddle 必需的环境变量（必须早于任何第三方 import）
    2. 加载 .env（import app.core.env）
    3. 数据库连通性检查（不建表，表由 Java 维护）
    4. 校验配置（生产环境关键配置错误会拒绝启动）
    5. 创建 FastAPI 应用（create_app）
    6. 启动 uvicorn（仅 __main__ 时）
"""

# ============================================================
# 最先设置的环境变量（必须在 import paddle 之前）
# 原因：paddle / OpenMP 在 import 阶段就会读取这些变量，晚了不生效
# ============================================================
import os  # 标准库：读写进程级环境变量
os.environ.setdefault('KMP_DUPLICATE_LIB_OK', 'TRUE')  # 允许 OpenMP 运行库重复加载，否则 Windows 下 paddle 会崩溃
os.environ.setdefault('OMP_NUM_THREADS', '1')  # 限制 OpenMP 线程数为 1，防止 OCR 场景下 CPU/内存被抢占

# 修复 Windows 控制台 emoji 输出编码问题
import sys  # 标准库：平台标识、退出进程
if sys.platform == "win32":  # 仅 Windows 需要处理 GBK 控制台
    try:  # reconfigure 在部分版本/被重定向的流上不可用
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # 输出强制 UTF-8，无法编码的字符用 ? 替换
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")  # 错误流同样处理，保证日志 emoji 不崩进程
    except Exception:
        pass

# ============================================================
# 环境变量加载（必须在 config 导入之前）
# ============================================================
import app.core.env  # noqa: F401  # isort:skip  # 副作用导入：加载 .env 到 os.environ，必须早于 config

# ============================================================
# 项目内部导入
# ============================================================
from app.core.config import config  # 全局配置
from app.core.startup import (  # 启动期自检（已从本文件拆出）
    check_database_connection,
    safe_print,
    validate_config,
)

# ============================================================
# FastAPI 可用性探测（只捕获 ImportError）
# ============================================================
try:
    import fastapi  # noqa: F401
    HAS_FASTAPI = True
    fastapi_import_error = None
except ImportError as exc:  # 依赖未安装（最常见：没装 requirements.txt）
    HAS_FASTAPI = False
    fastapi_import_error = exc


# ============================================================================
# 启动自检（与拆分前行为一致：模块导入即执行）
# ============================================================================
check_database_connection()  # 生产连接失败会直接抛异常中断启动
validate_config()  # 生产关键配置错误会直接抛异常中断启动


# ============================================================================
# 创建应用实例（由 app/app.py 装配）
# ============================================================================
if HAS_FASTAPI:
    from app.app import create_app

    app = create_app()  # uvicorn 通过 "main:app" 引用它
else:
    msg = (
        "FastAPI 未安装或导入失败：%s\n"
        "请在虚拟环境中安装依赖（例如：python -m pip install -r requirements.txt），"
        "然后重新运行应用。" % fastapi_import_error
    )
    if __name__ != "__main__":  # 直接运行脚本时下面会单独打印，这里只处理被 import 的情况
        try:
            from app.core.logger import logger as app_logger
            app_logger.warning(msg)
        except Exception:
            pass


# ============================================================================
# 启动入口（仅直接运行本文件时执行）
# ============================================================================
if __name__ == "__main__":
    import uvicorn  # 延迟导入：外部用 uvicorn/gunicorn 启动时不需要

    safe_print("=" * 60)
    safe_print(f"🚀 智能教务管理系统启动 (环境: {config.ENV})")
    safe_print("=" * 60)

    if not HAS_FASTAPI:
        safe_print("❌ FastAPI 不可用，应用无法启动")
        safe_print(f"   原因: {fastapi_import_error}")
        sys.exit(1)  # 非零退出码，便于脚本/容器编排感知失败

    if not config.IS_PRODUCTION:
        _local_base = "http://127.0.0.1:%d" % config.server.PORT
        safe_print("📚 接口文档：%s/docs" % _local_base)
        safe_print("📖 ReDoc文档：%s/redoc" % _local_base)

    safe_print(f"🔧 调试模式：{config.DEBUG}")
    safe_print(f"🎯 OCR语言：{config.ocr.LANG}")
    safe_print(f"🔐 API Key 鉴权：{'启用' if config.api.API_KEY_ENABLED else '未启用'}")
    safe_print("=" * 60)

    uvicorn.run(
        "main:app",  # 字符串引用，支持 reload 子进程重新导入
        host=config.server.HOST,  # 监听地址，默认仅监听本机
        port=config.server.PORT,  # 监听端口，默认 8000
        reload=config.server.RELOAD,  # 热重载开关（开发环境默认开启）
        log_level=config.server.LOG_LEVEL,  # 日志级别，默认 info
    )
