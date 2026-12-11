# pylint: skip-file
# ↑ 项目统一：跳过静态检查

"""
系统级路由
=========
从 main.py 拆出：根路径 + 健康检查。

    GET /             —— 服务基本信息
    GET /health/live  —— 存活探针（只看进程，不查依赖，用于 K8s livenessProbe）
    GET /health/ready —— 就绪探针（检查 DB / OCR 路由 / 第三方 key，用于 readinessProbe）
    GET /health       —— 兼容旧调用方，行为等同 /health/ready

【为什么拆出来】
这些端点与业务无关，属于基础设施能力；放在路由层可被统一注册、统一测试。

【探针区别（很重要）】
    liveness  失败 → K8s 重启 pod。因此绝不能检查数据库，否则 DB 抖动会导致全量重启。
    readiness 失败 → K8s 把 pod 从 Service 摘掉（不重启）。因此要检查依赖，避免把流量打到不可用的实例。
"""

# ============================================================
# 第三方库导入
# ============================================================
from fastapi import APIRouter, Header, HTTPException, Request  # APIRouter 用于定义子路由；Request 用于读取 app.state
from fastapi.responses import JSONResponse  # 需要动态设置状态码（200/503）
from sqlalchemy import text as sql_text  # 包装原生 SQL，跨方言安全执行

# ============================================================
# 项目内部导入
# ============================================================
from app.core.config import config  # 读取 ENV 与第三方 key 配置
from app.db.database import engine  # 数据库引擎，用于 SELECT 1 探活


router = APIRouter(tags=["系统"])  # 所有端点归入"系统"分组，OpenAPI 文档按组展示


# ============================================================================
# 根路径
# ============================================================================
@router.get("/")  # 注册 GET /
def read_root():  # 同步函数，FastAPI 自动放到线程池执行
    """根路径：返回最基本的服务信息，用于快速确认服务活着且配置加载正常"""
    return {  # 同步函数即可，FastAPI 会自动放到线程池执行
        "message": "欢迎使用智能教务系统！",  # 固定欢迎语
        "environment": config.ENV,  # 当前环境（development/testing/production）
        "version": "1.0.0",  # 版本号
    }  # 响应体结束


# ============================================================================
# 存活探针
# ============================================================================
@router.get("/health/live")  # 注册 GET /health/live
def health_live():  # 无参数：不依赖任何外部资源
    """
    存活探针：进程能响应就返回 200

    【为什么只返回 ok】
    liveness 失败会让 K8s 重启 pod，不能因为"MySQL 暂时不可用"
    就重启——那会让整个服务雪崩。liveness 只检查进程本身。
    """
    return {"status": "ok"}  # 不做任何依赖检查：能返回就说明事件循环与进程正常


# ============================================================================
# 就绪检查（内部复用）
# ============================================================================
def _collect_readiness(request: Request):  # 返回 (ready, checks) 二元组
    """
    收集就绪检查项

    参数：
        request：当前请求，用于读取 request.app.state.ocr_api

    返回：
        (ready, checks)
        ready  —— 全部关键项通过为 True
        checks —— 逐项明细，便于排障

    检查项：
    - database：执行 SELECT 1，验证 DB 真的能查
    - ocr_router：OCR 路由是否注册成功（由 create_app 写入 app.state）
    - 第三方服务：只判断 key 是否配置，不发真实请求（避免健康检查消耗配额）
    """
    checks = {}  # 收集每一项检查结果
    ready = True  # 总体就绪标记，任何关键项失败置 False

    # 1. 数据库连接检查（真正执行 SQL）
    try:  # 每次探针都真实查一次，避免"连接池里是旧连接"造成假健康
        with engine.connect() as conn:  # 从池中取连接，用完自动归还
            conn.execute(sql_text("SELECT 1"))  # 最小成本验证读能力
        checks["database"] = "ok"  # 探活成功
    except Exception:  # 连接或执行失败
        checks["database"] = "unavailable"  # 公共探针仅返回依赖状态
        ready = False  # 标记不就绪

    if engine.dialect.name != "sqlite" and checks["database"] == "ok":
        try:
            with engine.connect() as conn:
                conn.execute(sql_text("SELECT practice_id FROM v_practice_grading_chargeable LIMIT 0"))
            checks["grading_settlement"] = "ok"
        except Exception:
            checks["grading_settlement"] = "unavailable"
            ready = False

    if engine.dialect.name != "sqlite":
        scanner_task = getattr(request.app.state, "scanner_task", None)
        scanner = getattr(request.app.state, "scanner", None)
        scanner_running = (scanner_task is not None and not scanner_task.done()
                           and scanner is not None and scanner.ready)
        checks["task_scanner"] = "ok" if scanner_running else "unavailable"
        ready = ready and scanner_running

    # 2. OCR 路由是否注册
    ocr_api = getattr(request.app.state, "ocr_api", None)  # 用 getattr 兜底，防止 state 上还没写入
    if ocr_api is not None:  # 模块导入成功的标志
        checks["ocr_router"] = "ok"  # 路由已注册
    else:  # 路由缺失意味着核心业务不可用
        checks["ocr_router"] = "not_registered"  # 记录原因
        ready = False  # 标记不就绪

    # 3. 第三方服务配置（只判断 key 是否配置，不实际请求）
    from app.service.ocr.baidu_ocr import configured as baidu_configured
    checks["baidu_ocr_configured"] = baidu_configured()
    checks["aliyun_ocr_configured"] = bool(config.alibaba_cloud.ACCESS_KEY_ID)  # 阿里云 OCR AK 是否配置
    checks["aliyun_vision_configured"] = bool(config.alibaba_cloud.DASHSCOPE_API_KEY)  # 视觉模型 key 是否配置

    return ready, checks  # 元组解包返回，调用方各取所需


# ============================================================================
# 就绪探针
# ============================================================================
@router.get("/health/ready")  # 注册 GET /health/ready
def health_ready(request: Request):  # 依赖 request 才能读 app.state
    """
    就绪探针：检查关键依赖，全部正常才返回 200

    任一关键检查失败返回 503，K8s 会把 pod 从 Service 摘掉。
    """
    ready, checks = _collect_readiness(request)  # 统一收集检查项
    return JSONResponse(  # 用 JSONResponse 以便动态设置状态码
        status_code=200 if ready else 503,  # 就绪 200，未就绪 503（K8s/LB 据此摘流）
        content={  # 响应体
            "status": "ready" if ready else "not_ready",  # 人类可读状态
            "environment": config.ENV,  # 环境标识，便于多集群区分
            "checks": checks,  # 逐项明细
        },  # content 结束
    )  # JSONResponse 构造结束


# ============================================================================
# 兼容旧端点
# ============================================================================
@router.get("/health")  # 注册 GET /health
def health_check(request: Request):  # 兼容旧调用方
    """
    兼容旧的健康检查端点（行为等同 /health/ready）

    保留这个端点是为了不破坏现有调用方（CI 脚本、监控配置等）。
    新代码请用 /health/live 和 /health/ready。
    """
    return health_ready(request)  # 直接复用就绪逻辑，避免两套实现产生分歧


def require_probe_token(token):
    import hmac
    import os

    expected = os.getenv("AI_RUNTIME_PROBE_TOKEN", "")
    if not expected or not token or not hmac.compare_digest(token.encode(), expected.encode()):
        raise HTTPException(status_code=403, detail="OCR 诊断权限不足")


@router.get("/internal/ai-runtime/prices")
def ocr_prices(x_runtime_probe_token: str = Header(default="")):
    require_probe_token(x_runtime_probe_token)
    from app.service.ocr.runtime_diagnostics import official_prices
    return official_prices()


@router.post("/internal/ai-runtime/test/{operation}")
def test_ocr(operation: str, x_runtime_probe_token: str = Header(default="")):
    require_probe_token(x_runtime_probe_token)
    from app.service.ocr.runtime_diagnostics import CATALOG, ROUTE_PROBES, probe
    if operation not in CATALOG and operation not in ROUTE_PROBES and operation != "dashscope_vision":
        raise HTTPException(status_code=404, detail="未知 OCR 接口")
    return probe(operation)
