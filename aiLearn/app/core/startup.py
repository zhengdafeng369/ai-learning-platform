# pylint: skip-file
# ↑ 项目统一：跳过静态检查

"""
启动期自检模块
=============
从 main.py 拆出，只负责"应用创建之前"的检查：

    1. safe_print                —— 带编码容错的打印（Windows GBK 控制台 emoji 会抛异常）
    2. check_database_connection —— 数据库连通性探活（不建表，表由 Java 维护）
    3. validate_config           —— 关键配置校验（生产 fail-fast，开发只告警）

【为什么单独成模块】
main.py 只保留"引导 + 组装"职责，检查逻辑可被脚本/测试单独复用，
也避免入口文件膨胀到几百行。

【调用时机】
main.py 在创建应用之前显式调用这两个检查函数（导入 main 就会执行），
因此生产环境配置错误会在 uvicorn 拉起前就中断进程。
"""

# ============================================================
# 第三方库导入
# ============================================================
from sqlalchemy import text as sql_text  # 把原生 SQL 字符串包装成可执行语句（防注入、跨方言）

# ============================================================
# 项目内部导入
# ============================================================
from app.core.config import config  # 全局配置：ENV/IS_PRODUCTION/第三方 key 等
from app.core.logger import logger as app_logger  # 项目统一日志器
from app.db.database import engine  # SQLAlchemy 引擎（连接池），探活用


# ============================================================================
# 启动横幅辅助
# ============================================================================
def safe_print(*args):  # 可变参数：接受任意个要打印的对象，行为对齐内置 print
    """
    带编码容错的 print，Windows GBK 控制台下 emoji 会抛 UnicodeEncodeError

    参数：
        *args：任意要打印的对象，行为与内置 print 一致
    """
    try:  # 先走正常打印路径（绝大多数环境一次成功）
        print(*args)  # 直接透传给内置 print
    except UnicodeEncodeError:  # 控制台编码不支持 emoji（典型：Windows GBK/cp936）
        try:  # 降级打印本身也可能失败，再包一层
            # 把所有参数降级成 ASCII（非 ASCII 字符变 ?）后再打印
            print(*(str(a).encode("ascii", "replace").decode() for a in args))  # 逐参数转 ASCII
        except Exception:  # 极端情况（如 stdout 已被关闭）
            pass  # 放弃打印，保证启动流程不中断


# ============================================================================
# 检查数据库连接（不建表）
# ============================================================================
def check_database_connection():  # 无返回值；失败时通过 raise/warning 表达结果
    """
    检查数据库连接（不建表，表结构由 Java 端维护）

    - 生产环境：连接失败 raise，fail fast
    - 开发环境：连接失败 warning 继续

    【为什么不建表】
    表结构是 Java 端 Flyway/手写 SQL 维护的，Python 侧只读不写 schema，
    避免两边建表逻辑冲突。
    """
    app_logger.info("🗄️ 检查数据库连接... (环境: %s)", config.ENV)  # 打点：记录环境，便于区分 prod/dev 行为
    try:  # 尝试从连接池取一个连接并执行 SQL
        with engine.connect() as conn:  # 上下文管理器保证连接用完后归还连接池（不关闭池本身）
            conn.execute(sql_text("SELECT 1"))  # 最轻量探活：验证 TCP + 认证 + 权限都通
        app_logger.info("✅ 数据库连接正常")  # 探活成功
    except Exception as exc:  # 连接失败 / 认证失败 / SQL 执行失败都走这里
        if config.IS_PRODUCTION:  # 生产环境数据库不可用属于致命问题
            app_logger.error("❌ 数据库连接失败（生产环境无法启动）: %s", exc)  # 以 error 级别记录，便于告警
            raise  # 向上抛出，中断启动（避免带病上线）
        app_logger.warning("⚠️ 数据库连接失败（开发环境继续）: %s", exc)  # 开发环境只告警，允许无 DB 调试非 DB 功能


# ============================================================================
# 启动配置校验
# ============================================================================
def validate_config():  # 无返回值；生产环境发现问题时抛 RuntimeError
    """
    启动时校验关键配置

    【分级策略】
    - 生产环境：关键配置错误 → raise，fail fast（拒绝启动）
    - 开发/测试：只 warning，不阻塞（方便本地调试）

    【检查项】
    1. SECRET_KEY 是否为默认值（生产环境必须自定义）
    2. API_KEY_ENABLED=true 时 API_KEY 是否为空
    3. 生产环境 ALLOWED_ORIGINS 是否为空
    4. 生产环境数据库 URL 是否用了硬编码默认值
    5. OCR 凭证 是否配置（只提示，不阻塞）
    """
    app_logger.info("🔍 校验配置...")  # 流程打点

    issues = []  # 严重问题集合：生产环境有任何一项就直接抛异常
    warnings = []  # 警告集合：只记录日志，不阻塞启动

    # ----------------------------------------------------------
    # 1. SECRET_KEY 检查
    # ----------------------------------------------------------
    if config.IS_DEFAULT_SECRET_KEY:  # 配置层已封装"是否等于默认值"，避免这里硬编码字符串比较
        msg = "SECRET_KEY 使用了默认值（可被伪造 token），生产环境必须自定义"  # 默认密钥意味着 token 可被伪造
        if config.IS_PRODUCTION:  # 生产环境视为致命
            issues.append(msg)  # 加入致命列表 → 拒绝启动
        else:  # 开发/测试只提示
            warnings.append(msg)  # 加入警告列表 → 继续启动

    # ----------------------------------------------------------
    # 2. API Key 鉴权一致性
    # ----------------------------------------------------------
    if config.api.API_KEY_ENABLED and not config.api.API_KEY.strip():  # 开了鉴权却没配 key
        # 开了鉴权却没配 key → 所有请求都会被拒，任何环境都算严重问题
        issues.append("API_KEY_ENABLED=true 但 API_KEY 为空，所有请求会被拒绝")  # 服务直接不可用
    elif not config.api.API_KEY_ENABLED and config.IS_PRODUCTION:  # 生产环境未开鉴权
        issues.append("生产环境必须设置 API_KEY_ENABLED=true 并配置 API_KEY")

    # ----------------------------------------------------------
    # 3. CORS 允许来源
    # ----------------------------------------------------------
    if config.IS_PRODUCTION and not config.api.ALLOWED_ORIGINS:  # 生产环境来源为空
        # 生产环境来源为空 → 浏览器跨域请求全部被拒，前端直接不可用
        issues.append("生产环境 ALLOWED_ORIGINS 为空，所有跨域请求将被拒绝")  # 前端跨域全部被拒

    # ----------------------------------------------------------
    # 4. 数据库 URL
    # ----------------------------------------------------------
    if config.IS_PRODUCTION:  # 开发本地用默认值很正常，只在生产检查
        try:  # DATABASE_URL 是 property，读取时可能抛异常（缺字段/生产未配置）
            db_url = config.database.DATABASE_URL  # 取出真实连接串
            if db_url and "root:root@127.0.0.1" in db_url:  # 命中硬编码默认连接串
                # 命中仓库里硬编码的默认连接串特征，生产连 localhost 默认账号几乎必然连错库
                issues.append(  # 生产连 localhost 默认账号几乎必然连错库
                    "生产环境数据库使用了硬编码默认 URL（root:root@127.0.0.1），"
                    "请通过 DATABASE_URL 环境变量配置真实地址"
                )  # 提示改用真实环境变量
        except Exception as e:  # 读取失败本身也是配置缺陷
            issues.append("数据库 URL 读取失败: %s" % e)  # 读取失败也是配置缺陷

    # ----------------------------------------------------------
    # 5. 当前链路凭证（仅提示，不阻塞）
    # ----------------------------------------------------------
    # 设计说明：只校验"当前生效链路"对应的凭证，不再无条件 import 各 OCR 模块。
    # 原因：import baidu_ocr 会连带 paddle/cv2 等重依赖首次加载，启动阻塞 20+ 秒；
    #       链路已切走时去 import 并校验闲置通道毫无意义。
    # 实现：从 DB 读当前 route，只对该 route 的 env 变量做轻量非空检查（不 import OCR 模块）。
    try:
        from sqlalchemy import text as _sql_text
        from app.db.database import engine as _engine
        with _engine.connect() as _conn:
            _row = _conn.execute(_sql_text(
                "SELECT paper_provider FROM t_ai_runtime_settings WHERE id=1"
            )).mappings().first()
        _route = (_row or {}).get("paper_provider", "baidu") if _row else "baidu"
    except Exception:
        _route = "baidu"

    _credential_checks = {
        # route: (env变量列表, 缺失时的提示)
        "baidu": (("BAIDU_OCR_API_KEY", "BAIDU_OCR_SECRET_KEY"), "百度 OCR 凭证未配置"),
        "aliyun": (("ALIYUN_OCR_ACCESS_KEY_ID", "ALIYUN_OCR_ACCESS_KEY_SECRET"), "阿里云 OCR 凭证未配置"),
        "volcengine": (("VOLCENGINE_ARK_API_KEY",), "火山方舟 API Key 未配置"),
    }
    _env_names, _missing_hint = _credential_checks.get(
        _route, (("BAIDU_OCR_API_KEY", "BAIDU_OCR_SECRET_KEY"), "未知链路凭证未配置")
    )
    import os as _os
    if not all((_os.getenv(n) or "").strip() for n in _env_names):
        warnings.append(f"{_missing_hint}（当前链路: {_route}）")

    # ----------------------------------------------------------
    # 6. 输出结果
    # ----------------------------------------------------------
    for w in warnings:  # 逐条输出警告，便于运维按行 grep
        app_logger.warning("⚠️ 配置警告: %s", w)  # %s 惰性格式化，未开该级别时不浪费 CPU

    if issues:  # 只要存在严重问题就进入统一处理
        for i in issues:  # 逐条打印，一次看清全部问题，不必反复重启
            app_logger.error("❌ 配置错误: %s", i)  # 逐条打印便于一次看全

        if config.IS_PRODUCTION:  # 生产环境：拒绝启动
            raise RuntimeError(  # 抛出异常中断进程，fail fast
                "生产环境存在 %d 项关键配置错误，拒绝启动（详见上方日志）" % len(issues)
            )  # 异常消息带数量，便于监控分类
        # 开发/测试：提示后继续，保证本地调试不被阻塞
        app_logger.warning(  # 开发环境只告警
            "⚠️ 存在 %d 项配置错误，开发环境继续启动（生产环境会拒绝）",
            len(issues),  # 惰性格式化参数
        )  # 提示继续启动
    else:  # 没有严重问题
        app_logger.info("✅ 配置校验通过")  # 正常路径日志
