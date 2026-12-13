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
    FIGURE_PROMPTS: Dict[str, str] = {
        "数学": "请描述图中的数学图形（类型、顶点标注、已知数据、特殊符号）。不要推理或解题。",
        "物理": "请描述图中的物理图表（元件、物理量、连接关系）。不要推理或解题。",
        "化学": "请描述图中的化学图表（仪器、试剂、装置连接）。不要推理或解题。",
        "通用": "请描述图中所有可见的元素、标注和数据。不要推理或解题。",
    }

    HANDWRITING_PROMPT: str = (
        "你是一个极度严谨的试卷手写提取器。\n"
        "这张图片中包含了印刷题干、图形、学生的手写笔迹，以及可能的印刷参考答案。\n"
        "【重点要求】：\n"
        "1. 对于选择题：只提取图片最右侧括号内、或明确作答横线上的选项字母（如 A、B、C、D）。绝对不要提取图形上的字母（如A,B,C）和草稿区的字母。\n"
        "2. 对于填空题：只提取题目最后横线（______）上的内容。\n"
        "3. 坚决忽略题目图形旁边的算式推导、乱涂乱画的草稿区内容。\n"
        "4. **坚决忽略任何印刷体的『答案：』『参考答案：』『解析：』『解：』字样及其后面的内容**——这些是印刷的，不是学生手写。\n"
        "5. **只提取笔画不规整、颜色与印刷体明显不同的手写笔迹**。印刷体（字形规整、颜色统一）一律跳过。\n"
        "6. 如果作答区是空白，直接返回空字符串。\n"
        "只输出最终作答内容，不要任何解释！"
    )

    # ============================================================
    # 解答题手写提取：完整抄录作答过程（客观题仍用上面的 HANDWRITING_PROMPT）
    # 背景：客观题只需要最终答案，但解答/证明/计算题必须保留推导步骤，
    #       否则 批改服务 会因"过程不完整"把正确作答判错。
    # ============================================================
    CHOICE_HANDWRITING_PROMPT: str = (
        "抄录这道选择题题干括号或专用作答横线中，学生实际写下的选项字母。"
        "忽略印刷的选项列表、题号、图中标号和其他题目的答案。"
        "不要解题或推测。只输出作答字母，例如 C 或 AC。看不清或没写时只输出 无。"
    )

    HANDWRITING_PROMPT_LONG: str = (
        "你是一个试卷手写笔迹提取器。\n"
        "这张图片包含印刷题干、图形，以及学生的手写笔迹。\n"
        "【任务】把学生在答题区写的内容按原顺序完整抄录出来：\n"
        "1. 算式、方程、几何证明步骤、文字说明，全部保留，不要省略；\n"
        "2. 数学符号用 LaTeX 表示（如 \\frac{1}{2}、\\angle B=\\angle D）；\n"
        "3. 只抄学生手写笔迹，不要抄印刷体题干、『参考答案』『解析』『解：』后的印刷内容；\n"
        "4. 不要总结、不要补全、不要判断对错；识别不清的字用 □ 代替；\n"
        "5. 如果答题区没有任何手写笔迹，只输出：未作答\n"
        "只输出抄录内容，不要任何解释！"
    )

    # 空白二次确认：判断切片里是否真的存在学生手写笔迹
    # 用于区分"学生没写"和"模型没识别出来"（假空白）
    HANDWRITING_CHECK_PROMPT: str = (
        "这是一道题目的截图，包含印刷题干和可能的学生手写笔迹。\n"
        "请判断答题区域是否存在学生手写的笔迹"
        "（笔画不规整、颜色或字体与印刷体明显不同）。\n"
        "只回答一个词：有 或 无。"
    )

    HANDWRITING_BLANK_KEYWORDS = (
        "无手写", "无作答", "横线处无", "未作答", "没有作答",
        "无内容", "没有书写", "未书写", "空白",
        "参考答案", "答案不唯一", "解析：", "解：", "标准答案",
    )

    END_TO_END_PROMPT: str = (
        "你是一个专业的试卷识别助手。请仔细分析这张试卷图片，"
        "识别其中的所有题目，严格按以下 JSON 格式返回（不要输出任何 JSON 之外的文字）：\n"
        "{\n"
        '  "total_questions": 题目总数,\n'
        '  "questions": [\n'
        "    {\n"
        '      "number": "题号",\n'
        '      "type": "题型",\n'
        '      "content": "题干内容，公式用 $...$ 包裹",\n'
        '      "options": [{"label": "A", "text": "选项内容"}],\n'
        '      "formulas": ["公式1"],\n'
        '      "has_figure": false,\n'
        '      "figure_description": null\n'
        "    }\n"
        "  ]\n"
        "}\n"
        "要求：\n"
        "1. 题型必须是以下之一：选择题/填空题/判断题/解答题/作图题/实验题/简答题/综合题/未知\n"
        "2. 公式必须用标准 LaTeX 表示，例如 $\\sqrt{5}$ 或 $x^2+y^2=r^2$\n"
        "3. 没有选项时 options 返回 []\n"
        "4. 没有公式时 formulas 返回 []\n"
        "5. 没有图形时 figure_description 返回 null\n"
        "6. 只输出 JSON，不要 markdown 代码块，不要任何说明\n"
    )