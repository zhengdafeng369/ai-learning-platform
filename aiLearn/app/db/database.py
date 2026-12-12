# pylint: skip-file
"""
数据库配置模块
=============
功能：
    - 配置 MySQL 数据库连接
    - 创建 SQLAlchemy 引擎
    - 提供数据库会话工厂 + FastAPI 依赖注入函数

⚠️ 表结构由 Java 端维护，Python 侧只做读写，不做 create_all。
"""

from typing import Generator
from time import monotonic
from hashlib import sha256

from sqlalchemy import create_engine, event
from sqlalchemy.orm import sessionmaker, Session

from app.core.config import config
from app.core.logger import logger


# ============================================================================
# 数据库连接配置（统一从 app.core.config 读取，值在 .env 中维护）
# ============================================================================
# 读取顺序：DATABASE_URL > 环境特定 URL > 环境默认值（详见 DatabaseConfig）
DATABASE_URL = config.database.DATABASE_URL

SQLITE_FALLBACK_URL = config.database.FALLBACK_SQLITE_URL


# ============================================================================
# 创建数据库引擎
# ============================================================================
def _create_engine_safe():
    """
    创建数据库引擎

    【降级策略（仅开发/测试环境）】
    - 缺驱动 / URL 格式错 → 降级 SQLite（保证应用能启动，方便排查非 DB 功能）
    - ⚠️ SQLite fallback 里**没有任何表**（表由 Java 端建在 MySQL），
      所有 DB 操作都会失败，仅用于开发时验证 OCR 识别等非 DB 功能

    【生产环境】
    - 失败时直接 raise，不 fallback
    - 原因：生产环境连不上 DB = 无法提供服务，fail fast 比"启动成功但全 500"好
    """
    try:
        return create_engine(
            DATABASE_URL,
            pool_pre_ping=config.database.POOL_PRE_PING,  # 取连接前 ping，自动剔除失效连接
            pool_recycle=config.database.POOL_RECYCLE,    # 定时回收，避免 MySQL 服务端主动断开
            echo=config.database.ECHO,
            hide_parameters=True,
            connect_args={"charset": "utf8mb4"} if "mysql" in DATABASE_URL else {},
        ), False
    except Exception as exc:
        if config.IS_PRODUCTION:
            # 生产环境：fail fast
            logger.error("❌ 生产环境数据库引擎创建失败: %s", exc)
            raise

        # 开发/测试环境：降级 SQLite（无表，仅保证启动）
        logger.warning(
            "创建数据库引擎失败: %s。降级为 SQLite（仅开发环境，SQLite 无表）",
            exc,
        )
        # SQLite 必须通过 connect_args 关闭 check_same_thread，URL 里的参数无效
        sqlite_engine = create_engine(
            SQLITE_FALLBACK_URL,
            echo=config.database.ECHO,
            hide_parameters=True,
            connect_args={"check_same_thread": False},
        )
        return sqlite_engine, True


engine, _is_fallback = _create_engine_safe()

# 作用：在 SQLAlchemy 驱动入口记录执行结果，用语句摘要关联同类查询。
# 目的：定位数据库延迟与失败，同时避免输出参数、SQL 正文和学生资料。
@event.listens_for(engine, "before_cursor_execute")
def _start_query(_connection, _cursor, statement, _parameters, context, _executemany):
    context.audit_started = monotonic()
    context.audit_statement = sha256(statement.encode()).hexdigest()[:16]


@event.listens_for(engine, "after_cursor_execute")
def _finish_query(_connection, cursor, _statement, _parameters, context, executemany):
    logger.info("数据库执行完成 statement=%s duration_ms=%d driver_rowcount=%s batch=%s",
                context.audit_statement, (monotonic() - context.audit_started) * 1000,
                cursor.rowcount, executemany)


@event.listens_for(engine, "handle_error")
def _failed_query(details):
    context = details.execution_context
    logger.warning("数据库执行失败 statement=%s type=%s",
                   getattr(context, "audit_statement", "-"), type(details.original_exception).__name__)


# 作用：记录 SQLAlchemy 连接的提交与回滚事件。
# 目的：区分单条 SQL 执行成功与数据最终提交，沿用当前请求或练习 trace ID。
@event.listens_for(engine, "commit")
def _commit_requested(_connection):
    logger.info("数据库事务提交开始")


@event.listens_for(engine, "rollback")
def _rollback_requested(_connection):
    logger.info("数据库事务回滚开始")


if _is_fallback:
    logger.warning(
        "⚠️ 当前使用 SQLite 兜底数据库（无任何表），"
        "所有 DB 操作将失败，仅用于开发环境验证非 DB 功能"
    )


# ============================================================================
# 数据库会话工厂
# ============================================================================
SessionLocal = sessionmaker(
    autocommit=False,
    autoflush=False,
    expire_on_commit=False,   # commit 后对象属性不过期，减少隐式查询
    bind=engine,
)


# ============================================================================
# FastAPI 依赖注入函数
# ============================================================================
def get_db() -> Generator[Session, None, None]:
    """
    FastAPI 依赖：每个请求一个 session，请求结束自动关闭

    使用方式：
        @router.get("/xxx")
        def handler(db: Session = Depends(get_db)):
            ...
    """
    db = SessionLocal()
    try:
        yield db
    finally:
        db.close()