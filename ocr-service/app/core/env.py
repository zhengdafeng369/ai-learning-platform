# pylint: skip-file
# app/core/env.py
# ↑ 项目统一：跳过静态检查

"""
环境变量加载模块
=============
按优先级加载环境变量：
    1. 进程已有的环境变量（命令行 / CI 环境注入）—— 最高优先级
    2. `.env` 文件 —— 补充进程未设置的变量
    3. `.env.{ENV}` 文件 —— 按需覆盖前两层的值

【ENV 从哪里读】
- 优先读进程环境变量 `ENV`（可通过 `ENV=production python main.py` 临时指定）
- 如果没有，读 `.env` 里的 `ENV`
- 如果都没有，默认 `development`

【安全提示】
- `.env` 加载使用 `override=False`，不会覆盖系统环境变量
  （CI/CD 里注入的 DATABASE_URL 等不会被本地文件覆盖）
- `.env.{ENV}` 使用 `override=True`，会在明确指定环境时覆盖
  （这是预期行为：production 配置应覆盖 development 默认值）
  但如果你的 CI 通过环境变量注入敏感配置，请把 `OVERRIDE_ENV_SPECIFIC`
  设为 False，让系统环境变量始终优先

【使用方式】
    # 在 main.py 或 app/__init__.py 的最顶部
    from app.core import env   # 触发加载即可，不需要导入任何变量
    # 之后再 import config、service 等模块，它们会读到已加载的环境变量
"""

# ============================================================
# 标准库导入
# ============================================================
import os
from pathlib import Path
from typing import List, Optional, Tuple

# ============================================================
# 第三方库导入
# ============================================================
from dotenv import load_dotenv

# 注意：这里刻意不在顶层导入 logger。
# logger 依赖 config，而 config 需要在 .env 加载完成后才能读到正确值。
# 因此日志改为"环境变量加载完成后再导入 logger 并输出"（见文件末尾）。
_LOAD_ERRORS: List[str] = []


# ============================================================================
# 配置
# ============================================================================
# 项目根目录：从当前文件位置向上推导（app/core/env.py → 上两级）
# 这样可以不管从哪个工作目录启动，都能找到项目根的 .env 文件
_PROJECT_ROOT = Path(__file__).resolve().parent.parent.parent

# 是否允许 .env.{ENV} 覆盖系统环境变量
# - True（默认）：本地开发方便，.env.production 可以覆盖本地 .env
# - False：CI/CD 场景推荐，系统环境变量最高优先级，配置文件只做补充
# 可通过环境变量 OVERRIDE_ENV_SPECIFIC 控制，避免改代码
OVERRIDE_ENV_SPECIFIC = os.getenv(
    "OVERRIDE_ENV_SPECIFIC", "true"
).lower() in ("1", "true", "yes")


# ============================================================================
# 内部工具
# ============================================================================
def _load_env_file(path: Path, override: bool) -> bool:
    """
    加载单个 .env 文件

    Args:
        path: 文件路径
        override: 是否覆盖已有环境变量

    Returns:
        是否成功加载
    """
    if not path.is_file():
        return False

    try:
        return load_dotenv(str(path), override=override)
    except Exception as e:
        # dotenv 解析失败（未闭合引号等）不应该让整个应用起不来；
        # 此时 logger 尚未初始化，先记录错误，末尾统一输出
        _LOAD_ERRORS.append("%s: %s" % (path, e))
        return False


def _resolve_env_value() -> str:
    """
    读取当前 ENV 值

    【读取顺序（重要）】
    1. 进程环境变量 ENV（命令行 / 已注入）
    2. 加载默认 .env 后再查 ENV
    3. 默认 development

    注意：这里的 load_dotenv 用的是 override=False，
    不会覆盖进程已有值，所以步骤 1 优先级最高。
    """
    # 1. 先看进程环境变量（命令行已设置）
    env_name = os.environ.get("ENV")
    if env_name:
        return env_name.strip()

    # 2. 加载 .env（不覆盖已有的），再从里面读 ENV
    _load_env_file(_PROJECT_ROOT / ".env", override=False)
    env_name = os.environ.get("ENV")
    if env_name:
        return env_name.strip()

    # 3. 兜底
    return "development"


# ============================================================================
# 加载流程（模块导入时执行一次）
# ============================================================================
def _init_env() -> Tuple[str, Optional[Path]]:
    """
    按优先级加载环境变量，返回 (ENV 值, 已加载的特定环境文件路径)
    """
    # 步骤 1：确定 ENV 值（内部会先加载 .env，确保 .env 里的 ENV 能被读到）
    env = _resolve_env_value()

    # 步骤 2：加载特定环境文件 .env.{ENV}
    env_specific_file = _PROJECT_ROOT / (".env.%s" % env)
    _load_env_file(env_specific_file, override=OVERRIDE_ENV_SPECIFIC)

    return env, env_specific_file if env_specific_file.is_file() else None


# 执行加载
env, env_specific_loaded = _init_env()

# ============================================================
# 延迟导入 logger（此时 .env 已全部加载，config 取值才是正确的）
# ============================================================
from app.core.logger import logger  # noqa: E402  # isort:skip

for _err in _LOAD_ERRORS:
    logger.error("加载 .env 文件失败: %s", _err)

logger.info("🌍 环境: %s | 特定环境文件: %s",
            env,
            env_specific_loaded.name if env_specific_loaded else "未使用")


# ============================================================================
# 便捷函数
# ============================================================================
def get_env() -> str:
    """获取当前环境名（development / production / test 等）"""
    return env


def is_production() -> bool:
    """是否为生产环境"""
    return env == "production"


def is_development() -> bool:
    """是否为开发环境"""
    return env == "development"


def is_test() -> bool:
    """是否为测试环境"""
    return env == "test"


# ============================================================================
# 显式导出
# ============================================================================
__all__ = [
    "env",
    "get_env",
    "is_production",
    "is_development",
    "is_test",
]