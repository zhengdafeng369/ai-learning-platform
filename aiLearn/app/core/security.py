# pylint: skip-file
# ↑ 项目统一：跳过静态检查

"""
安全工具模块
===========
功能：
    - 密码加密和验证
    - 使用 bcrypt 算法进行安全的密码散列

【bcrypt 的 72 字节限制（重要）】
bcrypt 算法只处理输入的前 72 字节，超出部分会被忽略。
- 英文/数字密码：72 个字符才到上限，几乎不会触发
- 中文密码：每个汉字 UTF-8 编码占 3 字节，24 个汉字就到上限
如果不处理，两个不同的超长密码可能生成相同的 hash。
本模块在 get_password_hash 中**显式检查并拒绝**超长密码，
避免静默截断带来的安全隐患。

【关于 bcrypt 4.1+ 的启动 warning】
passlib 1.7.4 与 bcrypt >= 4.1 组合时，启动日志会打印：
    (trapped) error reading bcrypt version
这是 passlib 读取 bcrypt 内部 __about__ 属性失败的已知问题，
**不影响加密和验证功能**。如需消除，可以：
    pip install "bcrypt<4.1"
或升级到 passlib 的 fork 版本。

依赖：
    - passlib: 密码处理库
    - bcrypt: 加密算法
"""

from typing import Optional

from passlib.context import CryptContext

from app.core.logger import logger


# ============================================================================
# 密码加密上下文配置
# ============================================================================
# 使用 bcrypt 算法进行密码加密
# deprecated="auto" 允许系统自动升级过时的密码哈希方法
pwd_context = CryptContext(
    schemes=["bcrypt"],
    deprecated="auto",
)


# bcrypt 的硬性长度上限（字节数，不是字符数）
BCRYPT_MAX_BYTES = 72


# ============================================================================
# 密码验证
# ============================================================================
def verify_password(
    plain_password: Optional[str],
    hashed_password: Optional[str],
) -> bool:
    """
    验证明文密码是否与哈希密码匹配

    【容错策略】
    - 任一参数为空/None → 返回 False，不抛异常
    - hash 格式错误（被截断、脏数据）→ 返回 False，记录 warning
    - 其他验证异常 → 返回 False，记录 error
    任何异常都不会向上抛，避免登录接口因脏数据返回 500。

    Args:
        plain_password: 用户输入的明文密码
        hashed_password: 数据库存储的哈希密码

    Returns:
        密码是否正确

    Examples:
        >>> verify_password("MyPassword123", "$2b$12$...")
        True
    """
    # 空值防御：登录表单可能提交 None（JSON 缺字段）
    if not plain_password or not hashed_password:
        return False

    try:
        return pwd_context.verify(plain_password, hashed_password)
    except Exception as e:
        # 最常见的异常是 UnknownHashError（hash 格式不认识，如被截断）
        # 其他异常包括 ValueError（密码不合法）等。
        # 统一返回 False，但记录日志便于排查脏数据。
        logger.warning("密码验证异常（按验证失败处理）: %s", e)
        return False


# ============================================================================
# 密码加密
# ============================================================================
def get_password_hash(password: str) -> str:
    """
    将明文密码转换为 bcrypt 哈希值

    【长度检查】
    bcrypt 仅处理前 72 字节，本函数显式拒绝超长密码以避免静默截断。

    Args:
        password: 原始密码（非空）

    Returns:
        bcrypt 哈希后的密码（可直接存储到数据库）

    Raises:
        ValueError: 密码为空或超过 72 字节（UTF-8 编码后）

    Examples:
        >>> get_password_hash("MyPassword123")
        "$2b$12$..."
    """
    # 空值检查：passlib 对空密码的处理依赖版本，显式拒绝更明确
    if not password:
        raise ValueError("密码不能为空")

    # bcrypt 的 72 字节限制：按 UTF-8 字节数检查，不是字符数
    pwd_bytes = password.encode("utf-8")
    if len(pwd_bytes) > BCRYPT_MAX_BYTES:
        raise ValueError(
            "密码长度超过 bcrypt 的 %d 字节上限（当前 %d 字节）。"
            "中文等非 ASCII 字符按 UTF-8 编码会占用更多字节。"
            % (BCRYPT_MAX_BYTES, len(pwd_bytes))
        )

    return pwd_context.hash(password)


# ============================================================================
# 显式导出
# ============================================================================
__all__ = [
    "pwd_context",
    "verify_password",
    "get_password_hash",
    "BCRYPT_MAX_BYTES",
]