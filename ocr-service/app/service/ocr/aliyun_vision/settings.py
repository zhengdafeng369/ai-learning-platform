# app/service/ocr/aliyun_vision/settings.py
"""阿里云视觉/OCR 统一配置。

所有硬编码参数集中在此，均支持 .env 覆盖。
端点与模型名优先沿用 config.alibaba_cloud，读不到再用默认值。
"""
import os
from typing import Dict

try:
    from app.core.config import config as _app_config
    _aliyun_cfg = getattr(_app_config, "alibaba_cloud", None)
except Exception:
    _aliyun_cfg = None

from app.prompt_registry import registry as _prompts


def _cfg(attr: str, default):
    val = getattr(_aliyun_cfg, attr, None) if _aliyun_cfg else None
    return val if val not in (None, "") else default


def _env_int(key: str, default: int) -> int:
    try:
        return int(os.getenv(key, str(default)))
    except (TypeError, ValueError):
        return default


def _env_bool(key: str, default: bool) -> bool:
    raw = os.getenv(key)
    if raw is None:
        return default
    return raw.strip().lower() in ("1", "true", "yes", "on")


def _env_str(key: str, default: str) -> str:
    val = os.getenv(key)
    return val if val not in (None, "") else default


class AliyunSettings:
    """阿里云视觉/OCR 参数集合，进程启动时固化。"""

    # ===== 端点 =====
    DASHSCOPE_URL: str = _env_str("ALIYUN_DASHSCOPE_URL", _cfg("DASHSCOPE_BASE_URL",
        "https://dashscope.aliyuncs.com/compatible-mode/v1"))
    OCR_ENDPOINT: str = _env_str("ALIYUN_OCR_ENDPOINT", _cfg("OCR_ENDPOINT",
        "ocr-api.cn-hangzhou.aliyuncs.com"))

    OCR_HTTPS_PROXY: str = _env_str("ALIYUN_OCR_HTTPS_PROXY", "")

    # ===== 视觉模型 =====
    VISION_MODEL: str = _env_str("ALIYUN_VISION_MODEL", _cfg("VISION_MODEL",""))
    # 主观题（解答/证明题）手写识别专用模型：
    # 密集手写、与印刷文字重叠时轻量模型转写能力不足，换更强的 VL 模型
    # 注意：qwen-vl-max-latest 对部分账号无权限（403），默认用 qwen3-vl-plus
    VISION_MODEL_LONG: str = _env_str("ALIYUN_VISION_MODEL_LONG", "qwen3-vl-plus")
    VISION_TIMEOUT: int = _env_int("ALIYUN_VISION_TIMEOUT", 300)
    VISION_TIMEOUT_LONG: int = _env_int("ALIYUN_VISION_TIMEOUT_LONG", 300)
    VISION_MAX_TOKENS: int = _env_int("ALIYUN_VISION_MAX_TOKENS", 1024)
    VISION_MAX_TOKENS_LONG: int = _env_int("ALIYUN_VISION_MAX_TOKENS_LONG", 4096)

    # ===== 切题策略 =====
    CUT_STRATEGY: str = os.getenv("OCR_CUT_STRATEGY", "auto").strip().lower()
    USE_STRUCTED: bool = _env_bool("OCR_USE_STRUCTED", True)
    ENABLE_VISION_FALLBACK: bool = _env_bool("OCR_ENABLE_VISION_FALLBACK", True)
    CUT_MAX_RETRIES: int = _env_int("OCR_CUT_MAX_RETRIES", 2)
    STRUCTED_EMPTY_FUSE: int = _env_int("OCR_STRUCTED_EMPTY_FUSE", 2)

    # ===== 预处理 =====
    PREPROCESS_ENABLED: bool = _env_bool("OCR_PREPROCESS", True)
    PREPROCESS_MIN_WIDTH: int = _env_int("OCR_MIN_WIDTH", 1500)
    PREPROCESS_JPEG_QUALITY: int = _env_int("OCR_JPEG_QUALITY", 92)

    # ===== SDK Runtime =====
    CONNECT_TIMEOUT_MS: int = _env_int("OCR_CONNECT_TIMEOUT_MS", 10000)
    READ_TIMEOUT_MS: int = _env_int("OCR_READ_TIMEOUT_MS", 60000)
    MAX_ATTEMPTS: int = _env_int("OCR_MAX_ATTEMPTS", 3)
    MAX_IDLE_CONNS: int = _env_int("OCR_MAX_IDLE_CONNS", 10)

    # ===== Prompts =====
    # 提示词正文统一放在仓库根 prompts/ 下，这里只保留原常量名，调用点无需改动。
    # 改文案请改 prompts/ 里的文件，并同步 manifest.json 的 sha256 与 version。
    FIGURE_PROMPTS: Dict[str, str] = {
        "数学": _prompts.text("vision.figure.describe.math"),
        "物理": _prompts.text("vision.figure.describe.physics"),
        "化学": _prompts.text("vision.figure.describe.chemistry"),
        "通用": _prompts.text("vision.figure.describe.generic"),
    }

    HANDWRITING_PROMPT: str = _prompts.text("vision.handwriting.objective")

    # ============================================================
    # 解答题手写提取：完整抄录作答过程（客观题仍用上面的 HANDWRITING_PROMPT）
    # 背景：客观题只需要最终答案，但解答/证明/计算题必须保留推导步骤，
    #       否则 批改服务 会因"过程不完整"把正确作答判错。
    # ============================================================
    CHOICE_HANDWRITING_PROMPT: str = _prompts.text("vision.handwriting.choice")

    HANDWRITING_PROMPT_LONG: str = _prompts.text("vision.handwriting.long")

    # 空白二次确认：判断切片里是否真的存在学生手写笔迹
    # 用于区分"学生没写"和"模型没识别出来"（假空白）
    HANDWRITING_CHECK_PROMPT: str = _prompts.text("vision.handwriting.blank_check")

    HANDWRITING_BLANK_KEYWORDS = (
        "无手写", "无作答", "横线处无", "未作答", "没有作答",
        "无内容", "没有书写", "未书写", "空白",
        "参考答案", "答案不唯一", "解析：", "解：", "标准答案",
    )

    END_TO_END_PROMPT: str = _prompts.text("vision.end_to_end.recognize")