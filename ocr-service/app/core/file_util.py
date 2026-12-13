# pylint: skip-file
# ↑ 项目统一：跳过静态检查

"""
文件操作工具模块
=============
功能：
    - 文件上传和管理
    - 文件验证（扩展名 + 文件头魔数）
    - 临时文件清理

【安全要点】
1. 文件名必须经过 `_sanitize_filename` 清洗，防止路径遍历（`../`）
2. 上传必须经过 `validate_upload` 完整校验（格式 + 大小 + magic number）
3. 同名文件自动加唯一前缀，避免覆盖
4. 写入使用"临时文件 + rename"保证原子性

依赖：
    - os / shutil / uuid: 标准库
"""

# ============================================================
# 标准库导入
# ============================================================
import os
import shutil
import time
import uuid
from pathlib import Path
from typing import Optional, Tuple

from app.core.config import config
from app.core.logger import logger


# ============================================================================
# 文件操作常量（统一从 app.core.config 读取，值在 .env 中维护）
# ============================================================================
# 支持的图片格式（扩展名，小写，不带点）
ALLOWED_FORMATS = tuple(
    sorted(ext.lstrip(".") for ext in config.upload.IMAGE_EXTENSIONS)
)

# 最大文件大小（MB）：与上传配置保持同一来源
MAX_FILE_SIZE_MB = config.upload.MAX_FILE_SIZE // (1024 * 1024)

# 上传目录（默认相对路径，可通过环境变量覆盖）
UPLOAD_DIR = str(config.upload.UPLOAD_DIR)


# ============================================================================
# 文件头魔数（Magic Number）映射
# ============================================================================
# 仅靠扩展名校验不够：把 .exe 改名为 .jpg 就能过。
# 这里校验文件头几个字节，确认它确实是声明的图片类型。
# 注意：webp 和 tiff 的头部有多种变体，这里只处理最常见的格式。
_MAGIC_NUMBERS = {
    b"\xff\xd8\xff": ("jpg", "jpeg"),               # JPEG
    b"\x89PNG\r\n\x1a\n": ("png",),                 # PNG
    b"BM": ("bmp",),                                # BMP
    b"GIF87a": ("gif",),                            # GIF87a
    b"GIF89a": ("gif",),                            # GIF89a
    b"II*\x00": ("tiff",),                          # TIFF (little-endian)
    b"MM\x00*": ("tiff",),                          # TIFF (big-endian)
    b"RIFF": ("webp",),                             # WEBP（需进一步看偏移 8 处）
}


# ============================================================================
# 文件验证
# ============================================================================
def validate_file_format(filename: str) -> bool:
    """
    验证文件扩展名是否允许

    Args:
        filename: 原始文件名

    Returns:
        是否为允许的扩展名

    Examples:
        >>> validate_file_format("photo.JPG")
        True
        >>> validate_file_format("README")
        False
        >>> validate_file_format("")
        False
    """
    if not filename:
        return False

    # 没有扩展名直接拒绝（原实现会返回整个文件名，行为不清晰）
    if "." not in filename:
        return False

    ext = filename.rsplit(".", 1)[-1].lower()
    return ext in ALLOWED_FORMATS


def validate_file_size(file_size_bytes: int) -> bool:
    """
    验证文件大小是否在限制范围内

    Args:
        file_size_bytes: 文件大小（字节）

    Returns:
        是否符合大小限制
    """
    if file_size_bytes is None:
        return False
    if file_size_bytes < 0:
        return False

    max_size_bytes = MAX_FILE_SIZE_MB * 1024 * 1024
    return file_size_bytes <= max_size_bytes


def _detect_magic_format(content: bytes) -> Optional[str]:
    """
    通过文件头魔数判断真实格式

    Args:
        content: 文件前若干个字节（至少 12 字节）

    Returns:
        识别出的扩展名（jpg/png/bmp/gif/tiff/webp 之一），无法识别时返回 None
    """
    if not content or len(content) < 4:
        return None

    for magic, exts in _MAGIC_NUMBERS.items():
        if content.startswith(magic):
            # WEBP 需要额外检查：RIFFxxxxWEBP
            if magic == b"RIFF" and len(content) >= 12:
                if content[8:12] != b"WEBP":
                    continue
            return exts[0]
    return None


def validate_upload(
    filename: str,
    content: bytes,
    max_size_mb: Optional[int] = None,
) -> Tuple[bool, str]:
    """
    上传文件完整校验（扩展名 + 大小 + 文件头魔数）

    推荐在上传接口一开始就调用，返回失败时直接拒绝请求。

    Args:
        filename: 原始文件名
        content: 文件内容（bytes）
        max_size_mb: 最大文件大小（MB），None 表示用 MAX_FILE_SIZE_MB

    Returns:
        (是否通过, 失败原因) —— 通过时原因为空字符串

    Examples:
        >>> ok, msg = validate_upload("a.jpg", open("a.jpg", "rb").read())
        >>> if not ok:
        ...     raise ValueError(msg)
    """
    # 1. 扩展名
    if not validate_file_format(filename):
        return False, "不支持的文件格式，允许: %s" % (", ".join(ALLOWED_FORMATS))

    # 2. 大小（用实际 content 长度，不信任外部传入的大小）
    limit = (max_size_mb if max_size_mb is not None else MAX_FILE_SIZE_MB) * 1024 * 1024
    if len(content) > limit:
        return False, "文件超过大小限制（%d MB）" % (limit // (1024 * 1024))

    # 3. 文件头魔数：确认文件内容与扩展名一致
    declared_ext = filename.rsplit(".", 1)[-1].lower()
    actual_ext = _detect_magic_format(content[:16])
    if actual_ext is None:
        return False, "无法识别的文件内容（可能是伪造扩展名）"
    # jpg 和 jpeg 视为同一类
    if actual_ext != declared_ext and not (
        {actual_ext, declared_ext} <= {"jpg", "jpeg"}
    ):
        return False, "文件扩展名(%s)与内容(%s)不一致" % (declared_ext, actual_ext)

    return True, ""


# ============================================================================
# 文件名 / 路径安全处理
# ============================================================================
def _sanitize_filename(filename: str) -> str:
    """
    清洗文件名，去掉路径成分和非法字符

    防护目标：
    - 路径遍历：`../../etc/passwd` → `passwd`
    - Windows 非法字符：`\\/:*?"<>|` → `_`
    - 隐藏文件前缀：`.bashrc` → `_bashrc`

    Args:
        filename: 原始文件名（可能包含路径）

    Returns:
        安全的基础文件名
    """
    if not filename:
        return "unnamed"

    # 1. 只取路径最后一段（去掉 `../../` 和 `C:\\` 等）
    # 同时处理 Windows 风格和 Unix 风格的路径分隔符
    base = os.path.basename(filename.replace("\\", "/"))

    # 2. 去掉首尾空白和点（避免 `.`、`..` 和隐藏文件）
    base = base.strip().strip(".")

    # 3. 非法字符替换为下划线
    for ch in '\\/:*?"<>|':
        base = base.replace(ch, "_")

    # 4. 空值兜底
    if not base:
        return "unnamed"

    # 5. 长度限制（大多数文件系统 255 字节，留余量）
    return base[:200]


def _get_unique_filepath(directory: str, filename: str) -> str:
    """
    在目录下生成一个不会覆盖已有文件的路径

    策略：加 uuid 前缀，如 `a.jpg` → `8f3e2a1b_a.jpg`
    """
    safe_name = _sanitize_filename(filename)
    unique_prefix = uuid.uuid4().hex[:8]
    return os.path.join(directory, "%s_%s" % (unique_prefix, safe_name))


# ============================================================================
# 文件保存 / 删除
# ============================================================================
def save_upload_file(
    file_content: bytes,
    filename: str,
    directory: str = UPLOAD_DIR,
) -> str:
    """
    保存上传的文件（带安全校验 + 原子写入）

    【安全保证】
    - 文件名经过 `_sanitize_filename` 清洗，不会有路径遍历
    - 同名文件自动加 uuid 前缀，不会覆盖
    - 先写临时文件，成功后 rename，避免留下半截文件

    Args:
        file_content: 文件内容
        filename: 原始文件名（不信任，内部会清洗）
        directory: 保存目录

    Returns:
        保存的文件完整路径

    Raises:
        ValueError: 文件格式或大小校验失败
        OSError: 写入失败
    """
    # 1. 前置校验（扩展名 + 大小 + 魔数）
    ok, reason = validate_upload(filename, file_content)
    if not ok:
        logger.warning("拒绝保存上传文件 %r: %s", filename, reason)
        raise ValueError(reason)

    # 2. 确保目录存在
    os.makedirs(directory, exist_ok=True)

    # 3. 生成唯一路径
    filepath = _get_unique_filepath(directory, filename)

    # 4. 原子写入：临时文件 → rename
    tmp_path = filepath + ".tmp"
    try:
        with open(tmp_path, "wb") as f:
            f.write(file_content)
        os.replace(tmp_path, filepath)   # 原子操作
    except Exception:
        # 写入失败时清理临时文件，避免残留
        if os.path.exists(tmp_path):
            try:
                os.remove(tmp_path)
            except OSError:
                pass
        raise

    logger.info("已保存上传文件: %s（%.2f KB）", filepath, len(file_content) / 1024)
    return filepath


def delete_file(filepath: str) -> bool:
    """
    删除文件

    使用 `try/except FileNotFoundError` 而不是 `if exists`，
    避免 TOCTOU 竞态（判断存在后文件被别人删了）。

    Args:
        filepath: 文件路径

    Returns:
        是否删除成功（文件不存在也返回 False）
    """
    try:
        os.remove(filepath)
        logger.info("已删除文件: %s", filepath)
        return True
    except FileNotFoundError:
        # 文件不存在，视为未删除
        return False
    except OSError as e:
        logger.warning("删除文件失败 %s: %s", filepath, e)
        return False


# ============================================================================
# 旧文件清理
# ============================================================================
def cleanup_old_files(directory: str, days: int = 7) -> int:
    """
    清理指定天数前的旧文件

    Args:
        directory: 目录路径
        days: 天数阈值

    Returns:
        删除的文件数量
    """
    if not os.path.isdir(directory):
        return 0

    deleted_count = 0
    cutoff_time = time.time() - (days * 86400)

    with os.scandir(directory) as entries:
        for entry in entries:
            try:
                if not entry.is_file(follow_symlinks=False):
                    continue
                if entry.stat(follow_symlinks=False).st_mtime < cutoff_time:
                    os.remove(entry.path)
                    deleted_count += 1
            except FileNotFoundError:
                # Another cleanup pass or the request may have removed it.
                continue
            except OSError as e:
                logger.warning("清理旧文件失败 %s: %s", entry.path, e)

    if deleted_count:
        logger.info("清理了 %d 个超过 %d 天的旧文件（目录: %s）",
                    deleted_count, days, directory)
    return deleted_count


# ============================================================================
# 文件信息
# ============================================================================
def get_file_size_mb(filepath: str) -> float:
    """
    获取文件大小（MB）

    Args:
        filepath: 文件路径

    Returns:
        文件大小（MB），文件不存在时返回 0.0
    """
    try:
        return os.path.getsize(filepath) / (1024 * 1024)
    except FileNotFoundError:
        return 0.0
    except OSError as e:
        logger.warning("获取文件大小失败 %s: %s", filepath, e)
        return 0.0


# ============================================================================
# 显式导出
# ============================================================================
__all__ = [
    "ALLOWED_FORMATS",
    "MAX_FILE_SIZE_MB",
    "UPLOAD_DIR",
    "validate_file_format",
    "validate_file_size",
    "validate_upload",
    "save_upload_file",
    "delete_file",
    "cleanup_old_files",
    "get_file_size_mb",
]