



# pylint: skip-file
# ↑ 本项目大量使用动态类型和第三方 SDK，静态检查噪音太大

"""
OCR识别服务模块（支持本地 + 阿里云双引擎）
==========================================

【双引擎说明】
- 本地引擎：PaddleOCR-VL，免费、离线、速度快
- 阿里云引擎：通义千问视觉模型 + 教育OCR，付费、精度高

【切换方式】
在 .env 文件中设置：
  OCR_ENGINE=baidu    # 百度主线路（默认）
  OCR_ENGINE=local    # 本地诊断

【业务流程】
1. 接收图片路径
2. 图片预处理（降噪、锐化、光照调整、去阴影）
3. 切题处理（基于 OCR 题号定位，精准切分每道小题）
4. 逐题调用 OCR 引擎进行文字识别
5. 合并结果并格式化返回

【大图保护】
所有读图入口统一走 _safe_imread：超过 2000 万像素时等比例缩小，
避免 cv2.imread 一张 120MB 的图导致容器 OOM。

【阿里云多页并发】
多张试卷用 ThreadPoolExecutor(3) 并发处理，5 张图从 ~30s 降到 ~10s。
并发数受 MAX_CONCURRENT_PAPERS 控制（阿里云 OCR QPS 通常 10+，3 并发安全）。

【图形/学科检测】
has_figure / detect_subject 已抽到 app.utils.text_analysis 公共模块，
本文件用别名 text_has_figure / text_detect_subject 引用（避免与 has_figure 参数名冲突）。

【夸克扫描适配（本版改动，输入图已是白底/摆正/无阴影/清晰的扫描件）】
本版本只针对"裁剪环节本身的损失"做优化，刻意不再做夸克已经做过的事情：
  P0-1 坐标/旋转一致性：送切题的 bytes 一律从内存里的 original 重新 encode，
       不再 f.read(磁盘)。夸克导出的图常带 EXIF，cv2.imread 会按 EXIF 转正，
       而磁盘字节未转正，两者坐标系差一次旋转会让裁剪整体错位。
  P0-2 切片落盘改 PNG：原 .jpg 有损压缩会破坏小字/上下标/手写笔画，浪费夸克的高清输入。
  P0-3 喂视觉模型（手写、图形描述）的 base64 改 PNG：手写对清晰度最敏感。
  P1   裁剪外扩 padding：阿里云切题框紧贴文字，上标/左括号/选项首字常被削掉。
  P1   小切片按需上采样：整页缩到 20MP 后小框切出来偏小，OCR/模型在小字上掉识别率。
  P2   图形描述触发放宽：原逻辑只认 content 里的"如图/△"关键词，content 残缺时
       该兜底的题反而漏调视觉模型；改为"命中关键词 或 content 偏短且裁剪图有墨迹"。
  附带 裁剪文件名改用"页码_题号"（p{页}_第{题}题），不再用返回序号或阿里云识别错的原始题号，排查时不会再对不上。
  ⚠️ 刻意去掉：deskew 倾斜校正 / 去阴影 / CLAHE / 去噪 / 二值化——夸克已全部做完，
     叠加只会过度处理、放大伪影，二值化还会丢手写与铅笔笔画。
"""

# ============================================================
# 标准库导入
# ============================================================
import re                     # 正则表达式，用于识别题号模式
import io                     # 多图拼接时在内存中编码 PNG
import os                     # 文件/进程操作（子进程隔离用到）
import sys                    # 解释器路径（子进程启动用当前虚拟环境）
import time                   # 计时器，记录各阶段处理耗时
import base64                 # 将二进制图片数据编码为 base64（阿里云接口要求）
import uuid                   # 生成批次短 ID，保证切片目录不冲突
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime  # 批次目录名使用时间戳
from pathlib import Path      # 面向对象的路径操作
from typing import Optional, Dict, Any, List, Tuple  # 类型标注

import cv2                    # OpenCV，负责图片读写、裁剪、编码
import numpy as np            # OpenCV 图片在内存中就是 np.ndarray

# ============================================================
# 项目内部模块导入
# ============================================================
from app.core.config import config                              # 全局配置
from app.service.ocr import image_crops, question_blocks
from app.service.ocr.choice_answers import CHOICE_TYPES, normalize_question_type
from app.service.ocr.paddle_engine import process_paddle_ocr_with_confidence  # 本地 OCR 引擎
from app.utils.image_preprocessor import ImagePreprocessor      # 图片保存工具
from app.utils.paddle_text_formatter import format_ocr_text     # 文本排版整理
from app.core.logger import get_trace_id, submit_with_trace
from app.service.ocr.provider_diagnostics import safe_field
from app.service.ocr.qwen_web import QwenWebUnavailable, enabled as web_recovery_enabled
from app.core.logger import logger                              # 统一日志器
from app.utils.paper_processor import preprocess_paper          # 试卷预处理
# 图形/学科检测（抽到公共模块，用别名避开 has_figure 参数名冲突）
from app.utils.text_analysis import (
    has_figure as text_has_figure,
    detect_subject as text_detect_subject,
)

# ============================================================
# 配置常量（统一从 app.core.config.ocr 读取，值在 .env 中维护）
# ============================================================
# 阿里云多页并发数（阿里云 OCR QPS 通常 10+，3 并发安全）
MAX_CONCURRENT_PAPERS = config.ocr.MAX_CONCURRENT_PAPERS

# 本地引擎处理时存放预处理图片和裁剪子图的临时目录
TEMP_DIR = Path(config.ocr.TEMP_DIR)

# 切题时一道题的最小高度（像素），低于此值认为不是独立题目
MIN_QUESTION_HEIGHT = config.ocr.MIN_QUESTION_HEIGHT

# 单张图片最多切分的题目数量，防止异常情况下无限切分
MAX_QUESTIONS = config.ocr.MAX_QUESTIONS

# 当前使用的引擎，从配置中读取
OCR_ENGINE = config.OCR_ENGINE

SHORT_CONTENT_LEN = config.ocr.SHORT_CONTENT_LEN


# 主观题题型：handed_lines 里的文本可作为作答原文交给批改模型
SUBJECTIVE_TYPES = {"填空题", "解答题", "计算题", "口算题"}

# 非作答行：纯数字是图表刻度，页码/分值标注属于版面信息
_HANDWRITING_NOISE = re.compile(
    r"^\s*(?:\d{1,3}(?:\.\d+)?|第\s*\d+\s*页.*|共\s*\d+\s*页.*|\d+\s*分)\s*$"
)


def _clean_handwriting_answer(handed_text: str) -> str:
    """保留主观题手写作答原文，剔除图表刻度、页码与分值标注。"""
    lines = []
    for line in (handed_text or "").splitlines():
        text = line.strip()
        if text and not _HANDWRITING_NOISE.match(text):
            lines.append(text)
    return "\n".join(lines)[:600]


def _pick_student_answer(question_type: str, handed_text: str, full_answer: Optional[bool] = None) -> str:
    """从切题API的 handed_lines 中提取可判分的作答。

    handed_lines 是"题目区域内识别为手写"的逐行结果，会把图表刻度、
    三段式表格里的印刷数字一起带出来。整段透传会让客观判分把这些标注
    当成学生答案判错，所以按题型分流：
    - 选择题：取 A-H 选项字母
    - 判断题：取 √ / ×
    - 主观题（填空/解答/计算/口算）：受 config.ocr.HANDWRITING_FULL_ANSWER 控制，
      灰度开启后去掉图表刻度等噪声行、按原文交给批改模型；关闭时留空，
      仍由独立答题卡提供
    """
    if not handed_text:
        return ""
    kind = normalize_question_type(question_type)
    if kind in CHOICE_TYPES:
        # 先剔除 LaTeX 片段，避免把公式里的字母（如 $H_{2}O$ 的 H）当成选项
        plain = re.sub(r"\$[^$\n]*\$", " ", handed_text)
        letters = re.findall(r"(?<![A-Za-z])[A-H]{1,4}(?![A-Za-z])", plain.upper())
        return "".join(dict.fromkeys("".join(letters)))
    if kind == "判断题":
        marks = re.findall(r"[√×✓✗]", handed_text)
        return marks[0] if marks else ""
    if kind in SUBJECTIVE_TYPES:
        enabled = config.ocr.HANDWRITING_FULL_ANSWER if full_answer is None else full_answer
        return _clean_handwriting_answer(handed_text) if enabled else ""
    return ""


# 切题API SubjectType → 图形描述提示词学科（1语文…9政治）
_CUT_SUBJECT_NAMES = {
    "1": "语文", "2": "数学", "3": "英语", "4": "物理", "5": "化学",
    "6": "历史", "7": "地理", "8": "生物", "9": "政治",
}

# 图形检测没命中时的兜底触发词：本账号的切题API目前不返回 figure_detection_result，
# 只能靠题干里的"如图/下表/各图"等线索决定是否调视觉模型补图形描述
_FIGURE_HINT = re.compile(
    r"如图|下图|上图|图中|图像|曲线|折线|柱状图|坐标图|示意图|各图|图所|如图所|"
    r"如表|表所示|下表|关系图|变化规律"
)

# 切题API对"纯公式选项行"（A. 1/K  B. K²  C. K⁻²）经常整行漏识别，
# 这类题只能靠视觉模型按选项字母转写补回
_OPTION_PROMPT = (
    "这张图片是一道选择题的完整切片。请只抄写题干之后以 A、B、C、D 开头的选项内容，"
    "公式用 LaTeX 表示；不要解题、不要改写题干、不要补全图中没有的文字。"
    '严格只返回 JSON：{"options":[{"letter":"A","text":"..."}]}。'
    "图中没有的选项不要编造；某个选项看不清时该条 text 写“看不清”；完全没有选项行时返回 {\"options\":[]}。"
)


def _option_labels(text):
    """题干里带内容的选项字母。

    切题API对纯公式选项经常只回 "A." 一个字母、公式整段丢失，
    这种"只有字母没有选项内容"的行不能算已识别出选项。
    """
    labels = set()
    for line in (text or "").splitlines():
        match = re.match(r"^\s*(?:【选项】)?([A-H])\s*[.．、]\s*(\S.*)$", line)
        if match and match.group(2).strip() not in ("", "看不清"):
            labels.add(match.group(1))
    return labels


def _transcribe_missing_options(question, token_collector=None):
    """选择题缺选项时，用视觉模型从题目切片里转写 A–D 选项。

    切题API的 page_text 对纯公式选项行（如 A. 1/K）经常整行丢失，
    选项不在 content 里，DeepSeek 无法把学生的字母作答映射到选项内容。

    Args:
        question: 单题字典，需含 type / content / crop_path；命中转写时会直接
            写回 content 与 options（原地修改，无返回值副本）。
        token_collector: Token 用量收集器（可选），透传给视觉模型调用。

    Returns:
        True 表示已用视觉模型补回通过校验的选项并写回 question；
        False 表示题型不符、切片缺失、模型不可用或校验未通过（此时不改动 question）。

    副作用：调用 DeepSeek 视觉模型（计费），并原地修改 question 的 content/options。
    """
    content = question.get("content") or ""
    if question.get("type") not in ("选择", "选择题") or len(_option_labels(content)) >= 2:
        return False
    crop = question.get("crop_path")
    if not crop or not Path(crop).exists():
        return False
    started = time.monotonic()
    try:
        service = _deepseek_vision_service(token_collector)
        if service is None:
            return False
        payload = OCRService._encode_crop_to_png_bytes(cv2.imread(str(crop)))
        if not payload:
            return False
        raw = service.describe_image(
            "data:image/png;base64," + base64.b64encode(payload).decode(),
            _OPTION_PROMPT, stage="vision_options", json_output=True) or ""
    except Exception as error:
        logger.warning("选项转写失败 question=%s error=%s 耗时=%dms", question.get("number"),
                       type(error).__name__, (time.monotonic() - started) * 1000)
        return False

    from app.service.ocr.llm_json import parse_loose_json
    parsed = parse_loose_json(raw, context="选项转写") or {}
    options = []
    for item in (parsed.get("options") if isinstance(parsed, dict) else None) or []:
        if not isinstance(item, dict):
            continue
        label = str(item.get("letter") or "").strip().upper()[:1]
        text = str(item.get("text") or "").strip()
        if label not in "ABCDEFGH" or not text or "看不清" in text:
            continue
        options.append({"label": label, "text": text})
    labels = [item["label"] for item in options]
    # 至少两个选项且从 A 开始，否则视为模型没读到选项行，不写回
    if len(options) < 2 or labels[0] != "A":
        logger.warning("选项转写未通过校验 question=%s 识别到=%s", question.get("number"), labels)
        return False
    # 题干里的残缺选项行（"A.\nB.\nD.$K^{-1/2}$"）要先清掉，
    # 否则入库时会和新补的完整选项叠在一起
    kept = [line for line in content.splitlines()
            if not re.match(r"^\s*(?:【选项】)?[A-H]\s*[.．、]", line)]
    question["content"] = "\n".join(kept).strip() or content
    question["options"] = options
    logger.info("选项转写完成 question=%s 补回选项=%d 耗时=%dms", question.get("number"),
                len(options), (time.monotonic() - started) * 1000)
    return True


def _deepseek_vision_service(token_collector=None):
    """图形描述与选项转写统一走 DeepSeek 视觉模型，不再引入第二家视觉供应商。"""
    from app.service.ocr.deepseek_correction_service import DeepSeekCorrectionService
    service = DeepSeekCorrectionService(token_collector=token_collector)
    return service if service.supports_image_transcription() else None


def _attach_figure_context(image, question, crop_dir, page_index, subject_type, token_collector=None):
    """按 figure_detection_result 裁出图形并生成描述。

    切题API只给图形类别和坐标，没有图内语义。不补描述时 DeepSeek 只能看到
    题干里的"如图"两个字，图表题只能判成无法作答。

    Args:
        image: 整页原图（numpy 数组），用于按检测框裁出图形区域。
        question: 单题字典；命中时原地写入 figure_paths / has_figure /
            figure_description / use_figure_description。
        crop_dir: 本次批次的切片归档目录。
        page_index: 页序号（0 起，日志里 +1 显示）。
        subject_type: 切题API 返回的学科编码，用于生成提示词。
        token_collector: Token 用量收集器（可选）。

    Returns:
        True 表示已写入图形描述；False 表示无可用图形、视觉模型不可用或调用失败
        （失败只记录 warning，不向上抛异常，调用方按"无描述"继续）。

    副作用：写图形切片文件、调用 DeepSeek 视觉模型（计费）、原地修改 question。
    """
    regions = [r for r in (question.get("figures") or [])
               if isinstance(r.get("bbox"), list) and len(r["bbox"]) == 4
               and float(r.get("score") or 0) >= 0.5]
    height, width = image.shape[:2]
    saved = []
    for index, region in enumerate(regions[:4], 1):
        x1, y1, x2, y2 = (int(v) for v in region["bbox"])
        x1, y1 = max(0, x1), max(0, y1)
        x2, y2 = min(width, x2), min(height, y2)
        if x2 - x1 < 20 or y2 - y1 < 20:
            continue
        target = crop_dir / f"p{page_index}_第{question.get('number')}题_图{index}.png"
        if OCRService._imwrite_safe(target, image[y1:y2, x1:x2].copy()):
            saved.append({"path": target, "class_name": region.get("class_name") or "其他",
                          "area": (x2 - x1) * (y2 - y1), "top": y1, "left": x1})
    saved.sort(key=lambda item: (item["top"] // 40, item["left"]))
    if saved:
        # 必须是字符串：figure_paths 会 json.dumps 进 t_question.figure_paths
        question["figure_paths"] = [str(item["path"]) for item in saved]
        question["has_figure"] = True

    # 描述对象：优先面积最大的检测框；没检测框时用题干切片兜底
    source = max(saved, key=lambda item: item["area"]) if saved else None
    if source is None:
        if not _FIGURE_HINT.search(question.get("content") or ""):
            return False
        crop_path = question.get("crop_path")
        if not crop_path:
            return False
        source = {"path": Path(crop_path), "class_name": "其他", "area": 0}

    started = time.monotonic()
    try:
        service = _deepseek_vision_service(token_collector)
        if service is None:
            logger.warning("图形描述跳过：DeepSeek 视觉模型不可用 page=%d question=%s",
                           page_index + 1, question.get("number"))
            return False
        if len(saved) >= 2:
            # 选择题的选项本身就是多张图，只描述一张等于没给选项；
            # 拼成一张并按阅读顺序编号，才能让模型把图和 A/B/C/D 对上
            payload = _figure_montage(saved)
            if not payload:
                return False
            description = (service.describe_image(
                "data:image/png;base64," + base64.b64encode(payload).decode(),
                f"这是同一道题里的 {len(saved)} 个图形区域，已按阅读顺序在左上角标号为 1..{len(saved)}"
                "（选择题的选项图通常与 A/B/C/D 一一对应）。"
                "请逐个描述每个图形的坐标轴、标注、曲线走势和关键数据，保留编号；"
                "不要解题，不要合并编号，看不清就说看不清。",
                stage="vision_figure") or "").strip()
        else:
            payload = OCRService._encode_crop_to_png_bytes(cv2.imread(str(source["path"])))
            if not payload:
                return False
            description = (service.describe_image(
                "data:image/png;base64," + base64.b64encode(payload).decode(),
                f"这是一道{_CUT_SUBJECT_NAMES.get(str(subject_type or ''), '')}题的图形区域"
                f"（图形类型：{source['class_name']}）。"
                "请描述图中的坐标轴、单位、标注、曲线走势和关键数据点；"
                "不要解题，不要补图中没有的内容，看不清就说看不清。",
                stage="vision_figure") or "").strip()
    except Exception as error:
        logger.warning("图形描述失败 page=%d question=%s error=%s 耗时=%dms",
                       page_index + 1, question.get("number"), type(error).__name__,
                       (time.monotonic() - started) * 1000)
        return False
    if not description:
        return False
    question["figure_description"] = description
    question["use_figure_description"] = True
    logger.info("图形描述完成 page=%d question=%s 图形数=%d 描述=%d字 耗时=%dms",
                page_index + 1, question.get("number"), len(saved), len(description),
                (time.monotonic() - started) * 1000)
    return True


def _figure_montage(saved) -> Optional[bytes]:
    """把多张图形区域横向拼成一张，并在左上角标注序号，便于模型区分选项图。"""
    from PIL import Image, ImageDraw
    pieces = []
    target_h = 320
    for item in saved:
        try:
            with Image.open(item["path"]) as raw:
                image = raw.convert("RGB")
        except OSError:
            continue
        ratio = target_h / max(1, image.height)
        pieces.append(image.resize((max(1, int(image.width * ratio)), target_h)))
    if len(pieces) < 2:
        return None
    gap, label_h = 12, 26
    canvas = Image.new("RGB", (sum(p.width for p in pieces) + gap * (len(pieces) - 1),
                               target_h + label_h), "white")
    draw = ImageDraw.Draw(canvas)
    left = 0
    for index, piece in enumerate(pieces, 1):
        canvas.paste(piece, (left, label_h))
        draw.text((left + 4, 4), str(index), fill=(200, 0, 0))
        left += piece.width + gap
    buffer = io.BytesIO()
    canvas.save(buffer, format="PNG")
    return buffer.getvalue()


class OCRService:
    @staticmethod
    def recognize_with_seed_pipeline(image, semantic_cutter, recognizers):
        """运行 V2.0 独立链路并返回兼容旧流程的逐题结果。

        该入口供灰度发布和后台重跑使用，调用方负责提供本地候选切题器及
        local/lightweight/vision 识别器。业务层仍可复用原有批改、答题卡和事务逻辑。

        Args:
            image: 单页原图（numpy 数组）。
            semantic_cutter: 语义切题器实例。
            recognizers: 识别器集合（local/lightweight/vision）。

        Returns:
            逐题结果列表，每题补齐 student_answer / options / review_reason 默认值。

        副作用：按链路配置调用外部识别接口；失败由被调链路抛出，本方法不吞异常。
        """
        from app.service.ocr.intelligent_pipeline import run_page
        logger.info("Seed V2.0 独立链路开始 图片=%dx%d", image.shape[1], image.shape[0])
        started = time.monotonic()
        results = run_page(image, semantic_cutter, recognizers)
        for question in results:
            question.setdefault("student_answer", question.get("handwriting_text", ""))
            question.setdefault("options", [])
            question.setdefault("review_reason", "")
        logger.info("Seed V2.0 独立链路结束 题目数=%d 耗时=%dms",
                    len(results), (time.monotonic() - started) * 1000)
        return results

    @staticmethod
    def recognize_seed_page(image, *, subject="", page_kind="试卷"):
        """运行单页 Seed V2.0 默认链路，供灰度发布入口调用。

        Args:
            image: 单页原图（numpy 数组）。
            subject: 学科标识，透传给链路用于提示词与规则。
            page_kind: 页面类型（"试卷" / "答题卡"）。

        Returns:
            run_seed_pipeline_page 的原始返回（含 questions 列表）。

        副作用：调用火山 Seed 外部接口；异常由被调方法抛出。
        """
        from app.service.ocr.intelligent_pipeline import run_seed_pipeline_page
        started = time.monotonic()
        logger.info("Seed 单页链路开始 subject=%s page_kind=%s", subject, page_kind)
        result = run_seed_pipeline_page(image, subject=subject, page_kind=page_kind)
        logger.info("Seed 单页链路结束 page_kind=%s 题目数=%d 耗时=%dms", page_kind,
                    len((result or {}).get("questions") or []), (time.monotonic() - started) * 1000)
        return result

    @staticmethod
    def _seed_page_qwen_fallback(image_path, page_index, *, subject, enable_handwriting, token_collector):
        """火山整页切题失败时，用千问网页版整页识别兜底单页。

        只在整页没有产出任何题目（异常或 0 题）时调用，属于备用链路，
        受 OCR_QWEN_WEB_ENABLED 控制。单页独立调用，失败只记录日志并返回空列表，
        不影响其他已成功的页面。

        Args:
            image_path: 单页图片路径。
            page_index: 页序号（0 起，日志里 +1 显示）。
            subject: 学科标识。
            enable_handwriting: 是否识别手写作答。
            token_collector: Token 用量收集器（可选）。

        Returns:
            兜底得到的题目列表；失败或未开启时返回空列表（不抛异常）。

        副作用：调用千问网页版外部接口（计费），并给兜底题目打 page_index /
            anchor_source / recognition_source 标记。
        """
        started = time.monotonic()
        logger.warning("火山整页无产出，启动千问整页兜底 page=%d", page_index + 1)
        try:
            recovered = OCRService.recognize(
                image_paths=[image_path], subject=subject, engine="qwen_web",
                split_questions=True, enable_handwriting=enable_handwriting,
                token_collector=token_collector,
            )
        except Exception as error:
            logger.warning("火山整页失败转千问兜底异常 page=%d error=%s",
                           page_index + 1, type(error).__name__)
            return []
        if not recovered.get("success"):
            return []
        questions = recovered.get("questions") or []
        for index, question in enumerate(questions, 1):
            number = str(question.get("number") or index)
            question["page_index"] = page_index
            question.setdefault("global_id", f"qwen_backup_p{page_index}_q{number}")
            question["anchor_source"] = "qwen_web"
            question.setdefault("recognition_source", "qwen_web")
        if questions:
            logger.info("火山整页失败已由千问兜底 page=%d 题数=%d", page_index + 1, len(questions))
        return questions

    @staticmethod
    def _recognize_with_seed(image_paths, *, split_questions=True, subject="", enable_handwriting=True,
                             token_collector=None):
        """按现有批改结果结构汇总火山引擎 Seed 页面结果。

        Seed 链路和旧的整页 OCR 不同：先由模型定位题目，再逐题识别。
        因此这里必须把定位框对应的原图切片落盘，否则批改结果只能显示
        “未取得题目切片”。答题卡则走同一个 Seed 账号的结构化整页识别，
        不再静默落到其他视觉供应商。

        Args:
            image_paths: 按页顺序排列的图片路径列表。
            split_questions: True=原卷切题；False=独立答题卡整页答案识别。
            subject: 学科标识，用于批次目录命名与图形描述提示词。
            enable_handwriting: 是否识别手写作答（透传给千问兜底链路）。
            token_collector: Token 用量收集器（可选）。

        Returns:
            试卷模式返回 {"success", "engine", "questions", "page_diagnostics",
            "failed_pages", "total_questions"}；答题卡模式返回
            {"success", "engine", "method", "answer_text", "answer_pages",
             "answer_page_failures", "total_lines"}。

        副作用：调用火山 Seed 切题/识别接口（计费）、写题目切片文件；单页失败
            只记录 warning 并进入 failed_pages，不向上抛异常。
        """
        if not split_questions:
            from app.service.ocr.volcengine_seed import recognize as seed_recognize

            answers = []
            failures = []
            prompt = (
                "这是独立答题卡图片。请只识别学生明确填写或勾选的答案，忽略姓名、学号、"
                "注意事项、页脚、印刷题干、分值和未标记选项。按题号合并同一题的全部小问。"
                "空白或无法确认时不要猜测。严格只返回 JSON："
                '{"answers":[{"number":"1","answer":"A"}]}。'
            )
            for page_index, path in enumerate(image_paths):
                page_started = time.monotonic()
                logger.info("Seed 答题卡页面识别开始 page=%d/%d", page_index + 1, len(image_paths))
                try:
                    image, _ = OCRService._safe_imread(path)
                    if image is None:
                        raise ValueError("image_read_failed")
                    encoded = OCRService._encode_crop_to_png_bytes(image)
                    if not encoded:
                        raise ValueError("image_encode_failed")
                    result = seed_recognize(encoded, prompt)
                    rows = result.get("answers") if isinstance(result, dict) else None
                    if not isinstance(rows, list):
                        raise ValueError("invalid_answer_card_result")
                    page_answers = []
                    for row in rows:
                        if not isinstance(row, dict):
                            continue
                        number = str(row.get("number") or "").strip()
                        answer = str(row.get("answer") or "").strip()
                        if number and answer and re.fullmatch(r"[1-9]\d{0,3}", number):
                            page_answers.append(f"{number}: {answer}")
                    answers.append("\n".join(page_answers))
                    logger.info("Seed 答题卡页面识别完成 page=%d 答案行数=%d 耗时=%dms",
                                page_index + 1, len(page_answers), (time.monotonic() - page_started) * 1000)
                except Exception as error:
                    logger.warning("Seed 答题卡识别失败 page=%d error=%s 耗时=%dms", page_index + 1,
                                   type(error).__name__, (time.monotonic() - page_started) * 1000)
                    answers.append("")
                    failures.append({"page": page_index + 1, "reason": type(error).__name__})
            answer_text = "\n".join(item for item in answers if item)
            # 允许答题卡部分页失败，交给后续匹配逻辑保留成功页并记录失败页；
            # 只有所有答题卡页都失败时才让批改任务进入失败状态。
            return {"success": bool(image_paths) and len(failures) < len(image_paths),
                    "engine": "volcengine", "method": "handwriting",
                    "answer_text": answer_text, "answer_pages": answers,
                    "answer_page_failures": failures, "total_lines": len(answer_text.splitlines())}

        questions = []
        page_diagnostics = []
        failed_pages = []
        crop_dir = OCRService._make_crop_batch_dir(f"{subject}_volcengine")
        # split_questions 表示原卷切题；答题卡走整页答案结构化识别。
        # 原卷+独立答题卡场景会把 enable_handwriting=False 传给原卷，不能据此
        # 把原卷误标成答题卡。
        page_kind = "试卷" if split_questions else "答题卡"
        for page_index, path in enumerate(image_paths):
            page_start = len(questions)
            page_started = time.monotonic()
            logger.info("Seed 试卷页面识别开始 page=%d/%d page_kind=%s",
                        page_index + 1, len(image_paths), page_kind)
            try:
                image, _ = OCRService._safe_imread(path)
                if image is None:
                    raise ValueError("image_read_failed")
                # 改用切题API（EduQuestionCut），不再走作业批改API
                from app.service.ocr.volcengine_cut import cut_page as volc_cut_page
                encoded = OCRService._encode_crop_to_png_bytes(image)
                if not encoded:
                    raise ValueError("image_encode_failed")
                cut_started = time.monotonic()
                cut_result = volc_cut_page(encoded)
                logger.info("Seed 整页切题完成 page=%d 题数=%d 耗时=%dms", page_index + 1,
                            len(cut_result.get("questions") or []),
                            (time.monotonic() - cut_started) * 1000)
                page_questions = cut_result.get("questions", [])
                for question_index, question in enumerate(page_questions, 1):
                    question.setdefault("page_index", page_index)
                    # 切题API返回的题号是"页内题号"（每页都从1开始）。
                    # 用户可能上传多套试卷的混合页，题号重复是真实数据特征，不是bug。
                    # 保留页内题号原样，由前端用"页码+题号"区分展示。
                    number = str(question.get("number") or question_index)
                    question.setdefault("global_id", f"volcengine_p{page_index}_q{number}")
                    # 切题API返回 _page_text（题干）和 _handed_text（学生手写），
                    # 下游 normalize/grading 期望 content / handwriting_text / student_answer。
                    page_text = question.get("_page_text") or ""
                    handed_text = question.get("_handed_text") or ""
                    question.setdefault("content", page_text)
                    question.setdefault("handwriting_text", handed_text)
                    # handed_lines 会把图表/三段式表格里的印刷数字也当手写识别进来，
                    # 原样当作答会让客观判分把"图表刻度"判成错误答案。
                    # 因此只在能确定作答形式时才落 student_answer：
                    # 选择题取 A-H 选项字母，判断题取 √/×，其余交给独立答题卡。
                    question.setdefault("student_answer", _pick_student_answer(question.get("type"), handed_text))
                    question.setdefault("options", [])
                    question.setdefault("page_region", True)  # 题干已由切题API给出，不再让 normalize 重新解析题号

                    # intelligent_pipeline 返回 position={x,y,width,height}；兼容旧结果中的 bbox。
                    position = question.get("position") or {}
                    if not all(key in position for key in ("x", "y", "width", "height")):
                        bbox = question.get("bbox") or []
                        if len(bbox) == 4:
                            x1, y1, x2, y2 = (int(value) for value in bbox)
                            position = {"x": x1, "y": y1, "width": x2 - x1, "height": y2 - y1}
                            question["position"] = position
                    if all(key in position for key in ("x", "y", "width", "height")):
                        x = max(0, int(position["x"]))
                        y = max(0, int(position["y"]))
                        raw_right = x + max(1, int(position["width"]))
                        raw_bottom = y + max(1, int(position["height"]))
                        right = min(image.shape[1], raw_right)
                        bottom = min(image.shape[0], raw_bottom)
                        # 静默裁剪会把"坐标基准不一致"变成一张错位的图，必须留痕
                        if right < raw_right or bottom < raw_bottom:
                            logger.warning(
                                "切题坐标超出页图范围 page=%d question=%s bbox=(%d,%d,%d,%d) 页图=%dx%d",
                                page_index + 1, number, x, y, raw_right, raw_bottom,
                                image.shape[1], image.shape[0],
                            )
                        if right > x and bottom > y:
                            crop = image[y:bottom, x:right].copy()
                            crop_path = image_crops.question_crop_path(crop_dir, page_index, number)
                            if OCRService._imwrite_safe(crop_path, crop):
                                question["crop_path"] = str(crop_path)
                                question["page_region"] = (x, y, right, bottom)
                            else:
                                logger.warning("Seed 题目切片保存失败 page=%d question=%s", page_index + 1, number)
                    # 图表题必须补图形描述，否则 DeepSeek 只看到"如图"，只能判无法作答
                    _attach_figure_context(image, question, crop_dir, page_index,
                                           cut_result.get("subject_type"), token_collector)
                    # 纯公式选项行常被切题API整行漏识别，缺选项时用视觉模型补回
                    _transcribe_missing_options(question, token_collector)
                    questions.append(question)
                # 切题API本身不返回 page_diagnostics，无需追加；保留兼容旧 Seed 链路
                if cut_result.get("page_diagnostics"):
                    page_diagnostics.append({"page": page_index + 1,
                                             "reason": cut_result["page_diagnostics"]})
            except Exception as error:
                failed_pages.append(page_index + 1)
                page_diagnostics.append({"page": page_index + 1, "reason": type(error).__name__})
                logger.warning("Seed 试卷识别失败 page=%d error=%s 耗时=%dms", page_index + 1,
                               type(error).__name__, (time.monotonic() - page_started) * 1000)
            # 备用链路：整页没有任何题目产出（异常或 0 题）时，用千问网页版整页识别兜底。
            # 只在整页失败时触发，部分成功仍以火山结果为准，避免重复或错位。
            if len(questions) == page_start and web_recovery_enabled():
                fallback_questions = OCRService._seed_page_qwen_fallback(
                    path, page_index, subject=subject,
                    enable_handwriting=enable_handwriting, token_collector=token_collector,
                )
                if fallback_questions:
                    questions.extend(fallback_questions)
                    if page_index + 1 in failed_pages:
                        failed_pages.remove(page_index + 1)
                    page_diagnostics[:] = [item for item in page_diagnostics
                                           if item.get("page") != page_index + 1]
            logger.info("Seed 试卷页面识别结束 page=%d 本页题数=%d 累计题数=%d 耗时=%dms",
                        page_index + 1, len(questions) - page_start, len(questions),
                        (time.monotonic() - page_started) * 1000)
        return {"success": bool(questions), "engine": "volcengine",
                "questions": questions, "page_diagnostics": page_diagnostics,
                "failed_pages": failed_pages, "total_questions": len(questions)}
    """
    OCR服务类，支持本地 + 阿里云双引擎

    本类不实例化，所有方法都是 staticmethod 或 classmethod。
    """

    # ================================================================
    # 类常量
    # ================================================================
    # 题号正则：行首可选空格 + 数字 + 分隔符（. 、 ) ））
    # 提升为类常量，避免每次调用重新编译
    QUESTION_PATTERN = question_blocks.QUESTION_PATTERN

    # 置信度阈值（用于质量评估）
    CONFIDENCE_THRESHOLDS = {
        "excellent": 0.95,    # ≥95%，可直接使用
        "good": 0.85,         # ≥85%，建议快速浏览
        "acceptable": 0.70,   # ≥70%，建议仔细校对
        "poor": 0.50          # ≥50%，需要人工校对；<50% 为 unreliable
    }

    # 阿里云客户端懒加载单例（整个应用生命周期只创建一次）
    _aliyun_vision_client = None

    # ================================================================
    # 阿里云客户端管理
    # ================================================================
    @classmethod
    def _get_aliyun_client(cls):
        """
        获取阿里云视觉客户端单例（懒加载）

        首次调用时按 config.alibaba_cloud 的凭证创建客户端并缓存到类属性，
        后续调用直接复用（避免本地模式启动即加载阿里云 SDK）。

        Returns:
            AliyunVisionClient 实例

        副作用：首次调用会实例化 SDK 客户端；凭证缺失时的行为由客户端决定。
        """
        if cls._aliyun_vision_client is None:
            # 延迟导入：避免本地模式加载阿里云 SDK 造成的启动延迟
            from app.service.ocr.aliyun_vision import AliyunVisionClient
            cls._aliyun_vision_client = AliyunVisionClient(
                api_key=config.alibaba_cloud.DASHSCOPE_API_KEY,
                access_key_id=config.alibaba_cloud.ACCESS_KEY_ID,
                access_key_secret=config.alibaba_cloud.ACCESS_KEY_SECRET
            )
            logger.info("阿里云视觉客户端已初始化（单例，后续请求复用）")
        return cls._aliyun_vision_client

    # ============================================================
    # 主入口方法
    # ============================================================
    @staticmethod
    def recognize(
            image_paths: List[str] = None,     # 新版：支持多张图片
            image_path: str = None,            # 旧版兼容：单张图片
            subject: str = "JHighSchool_Math", # 阿里云学科编码
            has_figure: bool = False,          # 是否检测图形并描述
            engine: str = None,                # 引擎选择，None 时使用配置值
            split_questions: bool = True,      # True=试卷切题模式；False=答题卡整图模式
            original_filename: Optional[str] = None,  # 原始文件名，用于返回结果
            enable_handwriting: bool = True,
            token_collector=None,               # Token 用量收集器（可选，用于落库 t_token_usage）
            runtime_settings=None,
            native_grading=False,
            defer_crop_recovery=False,
            progress_callback=None,
            **kwargs                           # 其余参数透传给本地流程
    ) -> Dict[str, Any]:
        """OCR识别主函数（支持试卷和答题卡双模式）

        按 engine 分发到三条互不相同的实现：volcengine 走火山 Seed 整页切题链路，
        baidu/aliyun/dashscope/qwen_web 走独立识别链路，其余走本地 PaddleOCR 子进程链路。

        Args:
            image_paths: 按页顺序排列的图片路径列表（新版入口）。
            image_path: 单张图片路径（旧版入口，仅在 image_paths 为空时生效）。
            subject: 学科编码（阿里云编码体系）。
            has_figure: 是否要求检测图形并生成描述。
            engine: 引擎名；None 时取配置值 OCR_ENGINE。
            split_questions: True=原卷切题；False=独立答题卡整页识别。
            original_filename: 原始文件名，仅用于返回结果展示。
            enable_handwriting: 是否识别手写作答。
            token_collector: Token 用量收集器（可选，用于落库 t_token_usage）。
            runtime_settings: 已加载的运行时链路设置；None 时按配置加载。
            native_grading: 是否透传给识别链路做原生判分。
            defer_crop_recovery: 是否把切片兜底推迟到 pipeline 统一处理。
            progress_callback: 页级进度回调（已处理页数, 总页数）。
            **kwargs: 其余参数，当前不透传（仅为兼容旧调用保留）。

        Returns:
            各链路统一结构的识别结果字典（questions / answer_text 等按模式不同）。

        Raises:
            ValueError: image_paths 与 image_path 都为空。
        """
        # 兼容旧版：如果只传了 image_path，就转成列表形式
        if image_path and not image_paths:
            image_paths = [image_path]
        if not image_paths:
            raise ValueError("必须提供 image_paths 或 image_path")

        if engine is None:
            engine = OCR_ENGINE

        logger.info("🔧 OCR引擎选择: %s", engine)
        logger.info("OCR 识别开始 engine=%s 页数=%d 切题=%s 手写=%s",
                    engine, len(image_paths), split_questions, enable_handwriting)

        if engine == "volcengine":
            return OCRService._recognize_with_seed(
                image_paths, split_questions=split_questions,
                subject=subject, enable_handwriting=enable_handwriting,
                token_collector=token_collector,
            )

        # 走阿里云分支：可以处理多图、切题、手写、图形描述
        if engine in ("baidu", "aliyun", "dashscope", "qwen_web"):
            from app.service.ocr.runtime_settings import load_runtime_settings
            if runtime_settings is None:
                from dataclasses import replace
                runtime_settings = load_runtime_settings()
                if engine != runtime_settings.ocr_route:
                    runtime_settings = replace(runtime_settings, paper_provider=engine, handwriting_provider=engine)
            return OCRService._recognize_with_aliyun(
                runtime_settings=runtime_settings,
                recovery_only=engine == "qwen_web",
                image_paths=image_paths,
                subject=subject,
                has_figure=has_figure,
                split_questions=split_questions,
                enable_handwriting=enable_handwriting,
                token_collector=token_collector,
                native_grading=native_grading,
                defer_crop_recovery=defer_crop_recovery,
                progress_callback=progress_callback,
            )

        # 走本地分支：本地引擎按单图处理，这里按页循环后合并（支持多页试卷）
        # 每页放到独立子进程执行：PaddleOCR 原生崩溃只会丢掉当前页，不会拖垮整个服务
        page_results = []
        for idx, path in enumerate(image_paths):
            logger.info("📄 本地引擎处理第 %d/%d 页: %s", idx + 1, len(image_paths), path)
            result = OCRService._recognize_local_page_isolated(
                image_path=path,
                split_questions=split_questions,
            )
            empty_card = not split_questions and not (result.get("answer_text") or result.get("text") or "").strip()
            empty_paper = split_questions and not any(
                (question.get("content") or "").strip() for question in result.get("questions") or [])
            if (not result.get("success") or empty_card or empty_paper) and web_recovery_enabled():
                logger.info("启动千问原页兜底 route=%s page=%d", engine, idx + 1)
                try:
                    recovered = OCRService.recognize(
                        image_paths=[path], subject=subject, engine="qwen_web", split_questions=split_questions,
                        enable_handwriting=enable_handwriting, token_collector=token_collector)
                    if recovered.get("success") and (split_questions or (recovered.get("answer_text") or "").strip()):
                        result = recovered
                        for question in result.get("questions", []):
                            question["page_index"] = idx
                except Exception as error:
                    logger.warning("本地 OCR 转千问失败 page=%d error=%s", idx + 1, type(error).__name__)
            page_results.append(result)
        result = page_results[0] if len(page_results) == 1 else OCRService._merge_local_results(page_results)
        if not split_questions:
            result["answer_pages"] = [
                (page.get("answer_text") or page.get("text") or "") if page.get("success") else ""
                for page in page_results
            ]
            result["answer_page_failures"] = [
                {"page": number, "reason": "empty_text" if page.get("success") else "local_ocr_failed"}
                for number, (page, answer) in enumerate(zip(page_results, result["answer_pages"]), 1)
                if not answer.strip()
            ]
        return result

    @staticmethod
    def _merge_cross_page_continuations(
        questions: List[Dict[str, Any]]
    ) -> List[Dict[str, Any]]:
        """
        合并跨页续题的孤立块

        【背景】
        题目横跨两页时，阿里云在第二页往往只切到后半段（内容以"②"/"(2)"开头），
        且题号缺失被回退成"6-1"这种编号，结果同一道题被算成两题。

        【判定条件（保守）】
        1. 该块是"题号回退"产生的编号（number_adjusted=True 且形如"页-序号"）
        2. 内容以 ②③…（或 (2)(3)…）开头，说明是续写的小问
        3. 紧邻的上一题是正常数字题号，且其题干里已经出现 ① 或 (1)

        满足三条才合并，避免把独立的题误并。
        """
        if not questions:
            return questions

        continuation = re.compile(r"^\s*(?:[②③④⑤⑥⑦⑧⑨]|[（(][2-9][)）])")
        plain_number = re.compile(r"^\d+$")
        fallback_number = re.compile(r"^\d+-\d+$")

        merged: List[Dict[str, Any]] = []
        for index, q in enumerate(questions):
            num = str(q.get("number") or "").strip()
            text = (q.get("content") or "").strip()
            prev = merged[-1] if merged else None

            is_continuation = (
                bool(q.get("number_adjusted"))
                and bool(fallback_number.match(num))
                and bool(continuation.match(text))
            )
            prev_is_main = (
                prev is not None
                and bool(plain_number.match(str(prev.get("number") or "").strip()))
                and bool(re.search(r"[①②]|[（(]1[)）]", prev.get("content") or ""))
            )

            if is_continuation and prev_is_main and index + 1 < len(questions):
                following = questions[index + 1]
                next_number = str(following.get("number") or "").strip()
                if (following.get("page_index") == q.get("page_index") and next_number.isdecimal()
                        and str(prev.get("number") or "").strip().isdecimal()
                        and int(next_number) > int(str(prev["number"]).strip()) + 1):
                    logger.warning("跨页续题前存在题号缺口，保留为未关联块: %s", num)
                    q["unlinked_continuation"] = True
                    merged.append(q)
                    continue

            if is_continuation and prev_is_main:
                # 题干续接
                prev["content"] = ((prev.get("content") or "").rstrip()
                                   + "\n" + text)
                # 手写答案续接
                handwriting = (q.get("handwriting_text") or "").strip()
                if handwriting:
                    prev["handwriting_text"] = (
                        (prev.get("handwriting_text") or "").strip()
                        + "\n" + handwriting
                    ).strip()
                    prev["handwriting_status"] = "ok"
                prev.setdefault("figure_paths", []).extend(q.get("figure_paths") or [])
                # 记录被并入的块，便于追溯切片
                prev.setdefault("merged_blocks", []).append({
                    "number": num,
                    "crop_path": q.get("crop_path"),
                })
                logger.info("   🔗 跨页续题并入第%s题: %s（%d 字）",
                            prev.get("number"), num, len(text))
                continue

            merged.append(q)
        return merged

    @staticmethod
    def _recognize_local_page_isolated(
        image_path: str,
        split_questions: bool = True,
    ) -> Dict[str, Any]:
        """
        在独立子进程中识别单页（进程级隔离）

        【为什么要隔离】
        PaddleOCR 底层是原生代码，遇到大图偶发 APPCRASH（Windows 事件日志可查），
        这种崩溃无法被 try/except 捕获，会直接杀掉整个服务进程。
        放到子进程后，崩溃只表现为"本页识别失败"，其余页面和接口仍然正常。

        Args:
            image_path: 单页图片路径。
            split_questions: 是否切题（作为命令行参数传给子进程）。

        Returns:
            与 _recognize_with_local 相同结构；失败时返回 success=False 的空结果
            （不抛异常，调用方按"本页失败"继续处理其余页）。

        副作用：启动独立 Python 子进程，并写/删一个临时 JSON 文件。
        """
        # 延迟导入：只有走本地引擎时才需要
        import json
        import subprocess
        import tempfile

        project_root = Path(__file__).resolve().parents[3]
        timeout = int(getattr(config.ocr, "LOCAL_PAGE_TIMEOUT", 300))
        fd, out_path = tempfile.mkstemp(prefix="local_ocr_", suffix=".json")
        os.close(fd)
        started = time.monotonic()
        logger.info("本地引擎单页子进程识别开始 split=%s timeout=%ss", split_questions, timeout)

        cmd = [
            sys.executable, "-m", "app.service.ocr.local_worker",
            str(image_path), out_path, "1" if split_questions else "0",
        ]
        try:
            proc = subprocess.run(
                cmd,
                cwd=str(project_root),
                env={**os.environ, "OCR_PARENT_TRACE_ID": get_trace_id()},
                capture_output=True,
                timeout=timeout,
            )
            if proc.returncode != 0:
                tail = (proc.stderr or b"").decode("utf-8", "replace")[-400:]
                raise RuntimeError("子进程退出码 %s: %s" % (proc.returncode, tail))

            with open(out_path, "r", encoding="utf-8") as f:
                result = json.load(f)
            logger.info("本地引擎单页子进程识别完成 success=%s 题数=%d 耗时=%dms",
                        bool(result.get("success")), len(result.get("questions") or []),
                        (time.monotonic() - started) * 1000)
            return result
        except subprocess.TimeoutExpired:
            logger.error("❌ 本地引擎单页识别超时（%ss），跳过该页: %s 耗时=%dms", timeout, image_path,
                         (time.monotonic() - started) * 1000)
            reason = "单页识别超时"
        except Exception as e:
            logger.error("❌ 本地引擎单页识别失败（子进程崩溃或异常），跳过该页: %s | %s 耗时=%dms",
                         image_path, e, (time.monotonic() - started) * 1000)
            reason = "单页识别失败: %s" % e
        finally:
            try:
                os.remove(out_path)
            except OSError:
                pass

        return {
            "success": False,
            "message": reason,
            "text": "",
            "formatted_text": "",
            "questions": [],
            "total_questions": 0,
            "processing_time": 0.0,
            "engine": "PaddleOCR-VL",
        }

    @staticmethod
    def _merge_local_results(results: List[Dict[str, Any]]) -> Dict[str, Any]:
        """
        合并多页本地识别结果

        本地引擎按单图设计，多页上传时需要逐页处理再合并：
        - 题目按页顺序拼接，global_id 加页前缀
        - 跨页重复题号追加 "#序号"（与阿里云分支同一套规则）
        """
        merged_questions: List[Dict[str, Any]] = []
        texts: List[str] = []
        total_time = 0.0
        success_any = False

        for idx, r in enumerate(results):
            success_any = success_any or bool(r.get("success"))
            total_time += float(r.get("processing_time") or 0)
            if r.get("text"):
                texts.append(r["text"])
            for q in r.get("questions") or []:
                q["global_id"] = "p%d_%s" % (idx, q.get("global_id") or q.get("number"))
                merged_questions.append(q)

        # 跨页重号处理：只加后缀保证唯一，不改真实题号
        seen: Dict[str, int] = {}
        for q in merged_questions:
            num = str(q.get("number") or "").strip() or "?"
            if num in seen:
                seen[num] += 1
                q["number"] = "%s#%d" % (num, seen[num])
                q["number_adjusted"] = True
            else:
                seen[num] = 1

        base = dict(results[0]) if results else {}
        base.update({
            "success": success_any,
            "text": "\n\n".join(texts),
            "formatted_text": "\n\n".join(texts),
            "questions": merged_questions,
            "total_questions": len(merged_questions),
            "processing_time": round(total_time, 2),
            "page_count": len(results),
            "failed_pages": [index for index, result in enumerate(results, 1) if not result.get("success")],
        })
        base.pop("question_summary", None)
        logger.info("🔗 本地引擎多页合并: %d 页 → %d 题，耗时 %.1fs",
                    len(results), len(merged_questions), total_time)
        return base

    # ================================================================
    # 工具方法：安全读图（超大图自动缩小，防 OOM）
    # ================================================================

    # ================================================================
    # 裁剪 / 增强 / 编码 工具方法
    # ================================================================


    # 保留服务的裁剪入口，实际像素处理统一由 image_crops 实现。
    _crop_by_position = staticmethod(image_crops._crop_by_position)
    _crop_has_ink = staticmethod(image_crops._crop_has_ink)
    _encode_crop_to_base64 = staticmethod(image_crops._encode_crop_to_base64)
    _encode_crop_to_png_bytes = staticmethod(image_crops._encode_crop_to_png_bytes)
    _safe_imread = staticmethod(image_crops._safe_imread)
    _upscale_if_small = staticmethod(image_crops._upscale_if_small)






    # ================================================================
    # 串题块二次拆分(修复'一个切片里出现两道题')
    # ================================================================
    # 选项行正则: 行首可选空格 + 单个字母 A-H + 分隔符, 用于识别'上一题残留的选项行'
    OPTION_LINE_PATTERN = question_blocks.OPTION_LINE_PATTERN
    _find_question_line_starts = staticmethod(question_blocks._find_question_line_starts)
    _looks_like_option_line = staticmethod(question_blocks._looks_like_option_line)
    _split_box_vertically = staticmethod(question_blocks._split_box_vertically)
    _split_cross_question_blocks = staticmethod(question_blocks._split_cross_question_blocks)
    _split_single_block = staticmethod(question_blocks._split_single_block)







    # ================================================================
    # 阿里云：单张试卷处理（供并发调用）
    # ================================================================
    @staticmethod
    def _make_crop_batch_dir(subject: str) -> Path:
        """
        创建本次识别的切片归档目录

        命名：outputs/crops/<日期_时间>_<学科>_<批次短ID>
        例如：outputs/crops/20261126_005447_JHighSchool_Math_ab12cd

        这样一次上传的所有页都落在同一个目录，便于按批次查看/清理，
        不会再出现一次请求散落在多个 UUID 文件夹里的情况。
        """
        safe_subject = re.sub(r"[^0-9A-Za-z_-]", "", str(subject)) or "unknown"
        batch_name = "%s_%s_%s" % (
            datetime.now().strftime("%Y%m%d_%H%M%S"),
            safe_subject,
            uuid.uuid4().hex[:6],
        )
        batch_dir = Path(config.alibaba_cloud.OCR_CROP_DIR) / batch_name
        batch_dir.mkdir(parents=True, exist_ok=True)
        logger.info("📁 切片归档目录: %s", batch_dir)
        return batch_dir

    # 手写识别把"空白作答"识别成这些占位词时，按未作答处理
    _BLANK_ANSWER_TEXTS = {
        "", "空", "无", "略", "无作答", "未作答", "没有", "无答案", "空题",
        "-", "—", "——", "（空）", "(空)", "（无）", "(无)",
        "n/a", "na", "none", "null",
    }

    @staticmethod
    def _normalize_handwriting(text: str) -> str:
        """
        规范化手写识别结果

        qwen 视觉模型对"没写答案"的题，常返回"空""无""略"等占位词，
        若直接当作学生答案送去批改，会被判成"错误"。
        这里统一清洗成空字符串，由调用方按"未作答"统计。

        Args:
            text: 视觉模型返回的手写识别文本

        Returns:
            清洗后的文本；占位词返回空字符串
        """
        if not text:
            return ""
        raw = str(text).strip()
        # 用于比较的形态：去掉空白/标点/LaTeX 符号后转小写
        compact = re.sub(r"[\s\.,，。;；:：、!！?？()（）\[\]【】$\\]", "", raw).lower()
        if compact in OCRService._BLANK_ANSWER_TEXTS:
            return ""
        return raw

    # 主观题题型关键词：需要完整提取推导过程，而不是只取最终答案
    _SUBJECTIVE_TYPE_KEYWORDS = ("解答", "计算", "证明", "综合", "应用", "阅读", "材料", "作文", "写作", "实验", "论述", "简答", "翻译")
    _SUBJECTIVE_CONTENT_KEYWORDS = ("证明", "（1）", "(1)", "续上页", "续见下页")

    @staticmethod
    def _is_subjective_question(q: Dict[str, Any]) -> bool:
        """
        判断是否为主观题（解答/计算/证明/综合/应用题）

        主观题必须完整提取作答过程，否则 批改服务 会因"过程不完整"判错。
        """
        qtype = str(q.get("type") or "")
        if any(k in qtype for k in OCRService._SUBJECTIVE_TYPE_KEYWORDS):
            return True
        content = str(q.get("content") or "")
        return any(k in content for k in OCRService._SUBJECTIVE_CONTENT_KEYWORDS)

    @staticmethod
    def _imwrite_safe(path, image) -> bool:
        """
        保存图片（支持中文/任意 Unicode 路径）

        【为什么不用 cv2.imwrite】
        Windows 下 cv2.imwrite 走的是 ANSI 路径，遇到
        "outputs/crops/xxx/第1题_数学.png" 这类中文路径会：
            1. 直接返回 False（切片静默丢失）
            2. 或写出乱码文件名（如 "绗琠棰榑鏁板.png"）
        改为"内存编码 + 二进制写入"即可完全规避。

        Args:
            path: 目标路径（可含中文）
            image: numpy 图像数组

        Returns:
            是否写入成功
        """
        try:
            target = Path(path)
            ext = target.suffix or ".png"
            ok, buf = cv2.imencode(ext, image)
            if not ok:
                return False
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(buf.tobytes())
            return True
        except Exception as e:
            logger.warning("图片写入失败 %s: %s", path, e)
            return False

    # ================================================================
    # 阿里云识别流程
    # ================================================================
    @staticmethod
    def _recognize_with_aliyun(
            image_paths: List[str],
            subject: str,
            has_figure: bool = False,
            split_questions: bool = True,
            enable_handwriting: bool = True,
            token_collector=None,
        runtime_settings=None,
        native_grading=False,
        recovery_only=False,
        defer_crop_recovery=False,
        progress_callback=None,
    ) -> Dict[str, Any]:
        """按选定链路执行整卷识别（含独立答题卡），全卷只锁定一条链路。

        Args:
            image_paths: 按页顺序排列的图片路径列表。
            subject: 学科标识（用于批次目录命名与化学等学科的特殊规则）。
            has_figure: 是否要求图形描述（透传给下游链路）。
            split_questions: True=原卷切题；False=独立答题卡整页识别。
            enable_handwriting: 是否识别手写作答。
            token_collector: Token 用量收集器（可选）。
            runtime_settings: 运行时链路设置；None 时使用默认 RuntimeSettings。
            native_grading: 是否让链路做原生判分。
            recovery_only: True 时强制走千问网页版（仅兜底场景）。
            defer_crop_recovery: 是否把切片兜底推迟到 pipeline 统一处理。
            progress_callback: 页级进度回调（已处理页数, 总页数）。

        Returns:
            统一结构的识别结果；页面全部失败时返回 success=False 并带
            failure_hint/failed_pages，不抛异常（单页异常只记录并进入 failed_pages）。

        副作用：调用外部 OCR/视觉接口（计费）、落盘切片、可选生成图形描述。
        """
        from app.service.ocr.independent_routes import recognize_page
        from app.service.ocr.recognition_fallback import (
            merge_vision_question, question_needs_vision, qwen_crop_batches, qwen_regions, read_card_with_fallback,
        )
        from app.service.ocr.runtime_settings import RuntimeSettings

        started = time.monotonic()
        settings = runtime_settings or RuntimeSettings()
        route = "qwen_web" if recovery_only else settings.ocr_route
        if not split_questions:
            answers = []
            failures = []
            for page, path in enumerate(image_paths, 1):
                page_started = time.monotonic()
                logger.info("答题卡页面识别开始 route=%s page=%d/%d", route, page, len(image_paths))
                try:
                    image, _ = OCRService._safe_imread(path)
                    if image is None:
                        raise ValueError("无法读取答题卡原图")
                    answer = read_card_with_fallback(route, image, OCRService, token_collector)
                    if not answer.strip():
                        failures.append({"page": page, "reason": "empty_text"})
                except Exception as error:
                    answer = ""
                    failures.append({"page": page, "reason": str(error) if isinstance(error, QwenWebUnavailable) else type(error).__name__})
                    logger.warning("答题卡第%d页识别失败：%s 耗时=%dms", page, type(error).__name__,
                                   (time.monotonic() - page_started) * 1000)
                answers.append(answer)
                logger.info("答题卡页面识别结束 page=%d 行数=%d 耗时=%dms", page,
                            len(answer.splitlines()), (time.monotonic() - page_started) * 1000)
            answer_text = "\n".join(answers)
            return {"success": True, "engine": route, "method": "handwriting",
                    "answer_text": answer_text, "answer_pages": answers, "answer_page_failures": failures,
                    "total_lines": len(answer_text.splitlines())}

        crop_dir = OCRService._make_crop_batch_dir(f"{subject}_{route}")

        def process(index):
            image, _ = OCRService._safe_imread(image_paths[index])
            if image is None:
                raise ValueError("无法读取试卷原图")

            def save(number, pixels):
                path = image_crops.question_crop_path(crop_dir, index, number)
                if not OCRService._imwrite_safe(path, pixels):
                    raise ValueError("切片保存失败")
                return str(path)

            def save_vision(number, pixels):
                return save(f"qwen_{number}", pixels)

            has_vision = web_recovery_enabled() and route != "qwen_web"
            page_questions, page_rules = [], []
            initial_error = None
            try:
                if route == "baidu":
                    from app.service.ocr.baidu_grading import recognize_baidu_page
                    page_questions, page_rules = recognize_baidu_page(
                        image, enable_handwriting, token_collector, OCRService, save, index, grade=native_grading)
                else:
                    page_questions, page_rules = recognize_page(
                        route, image, subject, enable_handwriting, token_collector, OCRService, save, index,
                        vision_fallback=route == "qwen_web")
                logger.info("主 OCR 页级输出 route=%s page=%d questions=%d stems=%d crops=%d answers=%d",
                            route, index + 1, len(page_questions),
                            sum(bool((q.get("content") or "").strip()) for q in page_questions),
                            sum(bool(q.get("crop_path")) for q in page_questions),
                            sum(bool(q.get("student_answer") or q.get("handwriting_text")) for q in page_questions))
                if page_questions and not any((q.get("content") or "").strip() for q in page_questions):
                    raise ValueError("主 OCR 整页未返回有效题干")
            except Exception as error:
                if not has_vision:
                    if route != "dashscope":
                        logger.warning("千问页面兜底未配置 route=%s page=%d", route, index + 1)
                    raise
                initial_error = error
                logger.warning("主 OCR 页面失败 route=%s page=%d error=%s reason=%s",
                               route, index + 1, type(error).__name__, safe_field(str(error)))

            if not has_vision:
                return page_questions, page_rules

            if initial_error is not None:
                raise initial_error
            # defer_crop_recovery=True 时 pipeline 后续会统一处理按题兜底
            if defer_crop_recovery:
                return page_questions, page_rules

            # 未 defer 模式下，才需要每页内的"切片兜底"（针对已切出的题缺图）
            def needs_web(question):
                return question_needs_vision(question, enable_handwriting) or (
                    ("chem" in subject.lower() or "化学" in subject) and re.search(
                        r"(?:环|烯|烷|苯|结构简式)[^，。；]{0,12}[（(]\s*[)）]", question.get("content") or ""))
            pending = [q for q in page_questions if needs_web(q)]
            targets = {}
            crops = []
            for q in pending:
                if not q.get("crop_path") or not needs_web(q):
                    continue
                pixels, _ = OCRService._safe_imread(q["crop_path"])
                if pixels is None:
                    logger.warning("千问批量兜底无法读取切片 page=%d question=%s", index + 1, q["number"])
                    continue
                number = str(q["number"])
                targets[number] = q
                crops.append((number, pixels))
            for batch in qwen_crop_batches(crops):
                try:
                    recovered = qwen_regions(
                        batch, enable_handwriting, token_collector, OCRService,
                        save_structure=(lambda number, tile, crop: save(f"{number}_structure_{tile}", crop))
                        if "chem" in subject.lower() or "化学" in subject else None,
                    )
                    for number, material in recovered.items():
                        merge_vision_question(targets[number], material, enable_handwriting)
                    logger.info("千问批量切片兜底 page=%d requested=%d verified=%d",
                                index + 1, len(batch), len(recovered))
                except Exception as error:
                    logger.warning("千问批量切片兜底失败 route=%s page=%d questions=%s reason=%s",
                                   route, index + 1, [number for number, _ in batch], safe_field(str(error)))
                    if isinstance(error, QwenWebUnavailable) and error.blocking:
                        break
            return page_questions, page_rules

        questions, rules, failed_pages = [], [], []
        failed_page_images = {}  # {page_index_1based: image_ndarray}
        web_error = None
        page_error = None
        total_pages = len(image_paths)
        processed_pages = 0
        with ThreadPoolExecutor(max_workers=min(MAX_CONCURRENT_PAPERS, len(image_paths))) as pool:
            futures = [submit_with_trace(pool, process, index) for index in range(len(image_paths))]
            for index, future in enumerate(futures, 1):
                try:
                    page_questions, page_rules = future.result()
                    questions.extend(page_questions)
                    rules.extend(page_rules)
                except Exception as error:
                    logger.warning("OCR 链路 %s 定位失败，page=%d，error=%s", route, index, type(error).__name__)
                    failed_pages.append(index)
                    if isinstance(error, QwenWebUnavailable):
                        web_error = str(error)
                    elif "上游拒绝访问" in str(error) and page_error is None:
                        page_error = f"第{index}页识别失败。{safe_field(str(error))}"
                    # 缓存失败页原图，供统一千问兜底使用
                    try:
                        img, _ = OCRService._safe_imread(image_paths[index - 1])
                        if img is not None:
                            failed_page_images[index] = img
                    except Exception:
                        pass
                processed_pages += 1
                if progress_callback:
                    try:
                        progress_callback(processed_pages, total_pages)
                    except Exception:
                        pass

        # ===== 统一千问兜底：把所有失败页拼成一张大图，一次送千问 =====
        if failed_page_images and web_recovery_enabled() and route != "qwen_web":
            logger.info("🔧 统一千问兜底：失败页=%s，拼图一次送千问", sorted(failed_page_images.keys()))
            try:
                import cv2
                # 把失败页按顺序竖向拼接，加页码水印方便千问区分
                target_w = 1200
                resized = []
                for pg_idx in sorted(failed_page_images.keys()):
                    img = failed_page_images[pg_idx]
                    h, w = img.shape[:2]
                    new_h = int(h * target_w / w)
                    img_r = cv2.resize(img, (target_w, new_h))
                    # 在左上角加水印"第X页"
                    cv2.putText(img_r, f"Page {pg_idx}", (20, 60),
                                cv2.FONT_HERSHEY_SIMPLEX, 2.0, (0, 0, 255), 4, cv2.LINE_AA)
                    resized.append(img_r)
                combined = cv2.vconcat(resized)

                # 用临时文件保存拼图
                import tempfile, os
                tmp_dir = tempfile.mkdtemp(prefix="qwen_combined_")
                combined_path = os.path.join(tmp_dir, "combined_failed_pages.jpg")
                ok, buf = cv2.imencode(".jpg", combined, [cv2.IMWRITE_JPEG_QUALITY, 80])
                if ok:
                    with open(combined_path, "wb") as f:
                        f.write(buf.tobytes())
                    # 转 base64 给 qwen_web
                    import base64
                    with open(combined_path, "rb") as f:
                        b64 = base64.b64encode(f.read()).decode()
                    data_url = f"data:image/jpeg;base64,{b64}"

                    # 调一次千问（带科目提示）
                    from app.service.ocr.qwen_web import request_json as qwen_request
                    # 把"失败页是哪几页"告诉千问
                    failed_list = sorted(failed_page_images.keys())
                    pages_desc = "、".join(f"第{p}页" for p in failed_list)
                    # 千问协议要求返回 {"request_id":"...","result":{...}}，
                    # 所以让千问把题目列表放在 result.questions 字段里
                    prompt = (
                        f"这是{subject}科目的试卷扫描图，包含以下失败页（已竖向拼接，每页左上角有 Page N 数字水印）：{pages_desc}。"
                        f"请识别这些页面中的所有题目和学生手写答案。"
                        f"对每道题输出题号(number)、题型(type)、题干(content)、学生作答(student_answer)。"
                        f"请按题目实际所在页对应的 Page N 水印识别。"
                        f"严格输出单个 JSON 对象，result 字段为对象，其中 questions 字段为题目列表。"
                    )
                    recovered = qwen_request(data_url, prompt, "combined_fallback", token_collector, 6000)
                    # recovered 是 result dict，里面应有 questions 列表
                    q_list = recovered.get("questions") if isinstance(recovered, dict) else None
                    if q_list and isinstance(q_list, list):
                        for q in q_list:
                            if isinstance(q, dict) and q.get("content"):
                                questions.append(q)
                        logger.info("✅ 统一千问兜底返回 %d 道题", len(q_list))
                        failed_pages = []
                    else:
                        logger.warning("统一千问兜底返回格式异常：%s", str(recovered)[:200])
            except Exception as error:
                logger.warning("统一千问兜底失败：%s: %s", type(error).__name__, safe_field(str(error)))
                if isinstance(error, QwenWebUnavailable):
                    web_error = str(error)

        if not questions:
            web_error = getattr(token_collector, "qwen_web_error", None) or web_error
            logger.warning("OCR 整卷识别失败 route=%s failed_pages=%s 耗时=%dms", route,
                           failed_pages, (time.monotonic() - started) * 1000)
            return {"success": False, "engine": route, "questions": [], "failed_pages": failed_pages,
                    "failure_hint": web_error or page_error or "所选 OCR 链路未能定位试卷，请检查服务或切换链路后重跑整卷"}

        from app.service.ocr.page_question_merge import merge_page_questions
        by_number = merge_page_questions(questions)
        qualified = any(q.get("page_qualified_number") for q in by_number.values())
        if route == "baidu" and not qualified:
            from app.service.ocr.local_grading import missing_printed_questions
            for missed in missing_printed_questions(by_number, rules):
                by_number[missed["number"]] = missed
        if qualified:
            logger.info("检测到不同原卷页的同号题，已使用页码区分，题数=%d",
                        sum(bool(q.get("page_qualified_number")) for q in by_number.values()))
            rules = []
        # Seed 切题可能漏标题号（number 为空串），排序时兜底为大值，避免 int('') 崩溃
        def _sort_key(item):
            raw = str(item.get("number") or "").strip()
            return int(raw) if raw.isdecimal() else 10 ** 9
        questions = sorted(by_number.values(), key=_sort_key)
        logger.info("OCR 整卷识别完成 route=%s 页数=%d 题目数=%d 失败页=%s 耗时=%dms",
                    route, len(image_paths), len(questions), failed_pages,
                    (time.monotonic() - started) * 1000)
        return {"success": True, "engine": route, "method": "ocr+handwriting",
                "total_questions": len(questions), "questions": questions, "failed_pages": failed_pages,
                "scoring_rules": [(start, size, kind, str(points) if points is not None else None)
                                  for start, size, kind, points in rules],
                "question_summary": [{
                    "number": q["number"], "original_number": q.get("original_number", q.get("number")),
                    "type": q.get("type", "未知"), "has_figure": bool(q.get("figure_paths")),
                    "has_handwriting": bool(q.get("handwriting_text")),
                    "handwriting_status": q.get("handwriting_status"),
                    "has_answer": bool(q.get("handwriting_text")),
                } for q in questions]}

    # ================================================================
    # 本地识别流程
    # ================================================================
    @staticmethod
    def _recognize_with_local(
        image_path: str,
        original_filename: Optional[str],
        min_confidence: float,
        preprocess: bool,
        split_questions: bool
    ) -> Dict[str, Any]:
        """使用本地 PaddleOCR-VL 识别试卷"""
        start_time = time.time()

        logger.info("=" * 60)
        logger.info("🔧 使用本地 PaddleOCR-VL 引擎")
        logger.info("   图片路径: %s", image_path)
        logger.info("   文件名: %s", original_filename or Path(image_path).name)
        logger.info("   预处理: %s", "开启" if preprocess else "关闭")
        logger.info("   切题模式: %s", "开启" if split_questions else "关闭")
        logger.info("=" * 60)

        TEMP_DIR.mkdir(parents=True, exist_ok=True)

        try:
            # ---------- 步骤 1：读图（超大图自动缩小） ----------
            logger.info("📖 步骤1/4: 读取图片...")
            image, was_resized = OCRService._safe_imread(image_path)
            if image is None:
                raise ValueError("无法读取图片: %s" % image_path)
            logger.info("   图片尺寸: %dx%d 像素", image.shape[1], image.shape[0])

            processor = ImagePreprocessor()

            # ---------- 步骤 2：预处理 ----------
            if preprocess:
                logger.info("🎨 步骤2/4: 专业试卷预处理...")
                # 如果入口已缩小，先落盘成临时文件，让 preprocess_paper 读小图
                # （否则 preprocess_paper 内部 cv2.imread 原图会二次 OOM）
                if was_resized:
                    shrunk_path = TEMP_DIR / "shrunk_{}".format(Path(image_path).name)
                    OCRService._imwrite_safe(shrunk_path, image)
                    input_for_preprocess = str(shrunk_path)
                    logger.info("   缩略图已落盘: %s", shrunk_path)
                else:
                    input_for_preprocess = image_path

                paper_info = preprocess_paper(input_for_preprocess)
                source_path = paper_info['processed_path']
                quality = paper_info['quality']

                if quality['processing_level'] == 'none':
                    logger.info("✅ 图片质量优秀，无需降噪")
                else:
                    logger.info("✅ 降噪完成，处理等级: %s", quality['processing_level'])

                processed_image = cv2.imread(source_path)
            else:
                logger.info("⏭️ 步骤2/4: 跳过预处理，直接使用原图")
                processed_image = image

            # 把预处理后的图另存到临时目录（便于调试时查看效果）
            processed_path = TEMP_DIR / "processed_{}".format(Path(image_path).name)
            processor.save_image(processed_image, str(processed_path))
            logger.info("💾 预处理图片已保存: %s", processed_path)

            # ---------- 步骤 3/4：切题 或 整图 ----------
            if split_questions:
                logger.info("✂️ 步骤3/4: 切题模式，基于OCR题号定位...")
                result = OCRService._process_with_split(
                    processor, processed_image, processed_path, original_filename
                )
            else:
                logger.info("📄 步骤3/4: 整图识别模式")
                result = OCRService._process_single_image(
                    processor, processed_path, original_filename, min_confidence, preprocess
                )

            elapsed = time.time() - start_time
            result["processing_time"] = round(elapsed, 2)
            logger.info("⏱️ 总处理耗时: %.2f 秒", elapsed)

            return result

        except Exception as e:
            elapsed = time.time() - start_time
            logger.error("❌ 本地OCR失败 (耗时 %.2f 秒): %s", elapsed, str(e), exc_info=True)
            return OCRService._error_response(original_filename or "", str(e))

        finally:
            if config.CLEANUP_TEMP_FILES:
                OCRService._cleanup_temp_dir()
            else:
                logger.info("📁 临时文件保留在: %s", TEMP_DIR)

    # ============================================================
    # 单张图片处理（不切题）
    # ============================================================
    @staticmethod
    def _process_single_image(
        processor: ImagePreprocessor,
        processed_path: Path,
        original_filename: Optional[str],
        min_confidence: float,
        preprocess: bool
    ) -> Dict[str, Any]:
        """处理单张图片（整图 OCR，不切题）

        Args:
            processor: 图片保存工具实例。
            processed_path: 预处理后的图片路径。
            original_filename: 原始文件名，用于返回结果展示。
            min_confidence: 供返回体记录的置信度阈值（<=0 时返回 None）。
            preprocess: 是否已应用预处理（透传到返回体）。

        Returns:
            整图识别结果字典（text / confidence / quality 等）。

        副作用：调用本地 PaddleOCR 引擎（无网络计费）；引擎异常向上抛出。
        """
        logger.info("🔍 调用 PaddleOCR 进行整图识别...")

        ocr_started = time.monotonic()
        result = process_paddle_ocr_with_confidence(str(processed_path))
        logger.info("✅ 整图识别调用返回，耗时 %dms", (time.monotonic() - ocr_started) * 1000)
        formatted_text = format_ocr_text(result["text"])
        file_name = original_filename or Path(processed_path).name
        quality_assessment = OCRService._assess_quality(result["avg_confidence"])

        logger.info("✅ 整图识别完成")
        logger.info("   识别行数: %d", result["total_lines"])
        logger.info("   平均置信度: %.4f", result["avg_confidence"])
        logger.info("   质量等级: %s", quality_assessment["level"])

        return {
            "success": True,
            "text": result["text"],
            "formatted_text": formatted_text,
            "file_name": file_name,
            "engine": "PaddleOCR-VL",
            "message": "文字识别成功",
            "confidence": {
                "avg": round(result["avg_confidence"], 4),
                "min": round(result["min_confidence"], 4),
                "threshold_used": min_confidence if min_confidence > 0 else None
            },
            "total_lines": result["total_lines"],
            "quality": quality_assessment,
            "preprocessing_applied": preprocess,
            "split_questions": False
        }

    # ============================================================
    # 切题模式（本地引擎核心逻辑）
    # ============================================================
    @staticmethod
    def _process_with_split(
        processor: ImagePreprocessor,
        processed_image: np.ndarray,
        processed_path: Path,
        original_filename: Optional[str]
    ) -> Dict[str, Any]:
        """
        切题处理流程：
        全图 OCR → 基于题号定位 → 计算 Y 范围 → 裁剪 → 二次 OCR → 合并结果

        Args:
            processor: 图片保存工具实例。
            processed_image: 预处理后的整页图像（numpy 数组）。
            processed_path: 预处理后图片的落盘路径（全图 OCR 从这里读）。
            original_filename: 原始文件名，用于返回结果展示。

        Returns:
            与 _process_single_image 同族的切题结果；检测不到题号时回退整图识别。

        副作用：写临时裁剪图、多次调用本地 PaddleOCR 引擎（无网络计费）。
        """
        logger.info("✂️ 开始切题处理（基于 OCR 题号定位）...")

        # ---------- 步骤 A：全图 OCR，主要拿每行的 Y 坐标 ----------
        logger.info("📷 步骤 A: 全图 OCR 定位...")
        full_started = time.monotonic()
        full_result = process_paddle_ocr_with_confidence(str(processed_path))
        logger.info("📷 步骤 A 完成，耗时 %dms", (time.monotonic() - full_started) * 1000)

        if not full_result or not full_result.get("lines"):
            logger.warning("⚠️ 全图 OCR 无结果，回退到整图识别")
            return OCRService._process_single_image(
                processor, processed_path, original_filename, 0.0, True
            )

        lines = full_result["lines"]

        # ---------- 步骤 B1：找到"一、选择题"之类的分节标题，跳过头部 ----------
        content_start = 0
        for i, line in enumerate(lines):
            text = line.get("text", "")
            if '选择题' in text or '填空题' in text or '解答题' in text or '一、' in text:
                content_start = i + 1
                break

        # ---------- 步骤 B2：扫描所有题号行 ----------
        question_starts = []
        for i, line in enumerate(lines):
            if i < content_start:
                continue
            text = line.get("text", "")
            match = OCRService.QUESTION_PATTERN.match(text)
            if match:
                num = int(match.group(1))

                # 过滤 0：题号从 1 开始，"0." 多为公式（如 0.5x²）或图形标注，直接丢弃
                if num < 1:
                    logger.debug("忽略非法题号 0: %s", text[:30])
                    continue
                # 过滤 1：页码、日期这种大于 100 的数字不可能是题号
                if num > 100:
                    continue
                # 过滤 2：OCR 碎片（如选项里的孤立数字）
                if len(text.strip()) < 5 and num < 10:
                    continue

                question_starts.append({
                    "number": num,
                    "index": i,
                    "y": line.get("y", 0),
                })

        if not question_starts:
            logger.warning("⚠️ 未检测到题号，回退到整图识别")
            return OCRService._process_single_image(
                processor, processed_path, original_filename, 0.0, True
            )

        # 超过单张图片题目数量上限，截断（防止异常情况下内存爆炸）
        if len(question_starts) > MAX_QUESTIONS:
            logger.warning("⚠️ 检测到 %d 道题目，超过上限 %d，已截断",
                           len(question_starts), MAX_QUESTIONS)
            question_starts = question_starts[:MAX_QUESTIONS]

        logger.info("检测到 %d 道题目: %s",
                   len(question_starts),
                   [q["number"] for q in question_starts])

        # ---------- 步骤 C：为每道题计算 Y 范围 ----------
        question_groups = []
        for i, qs in enumerate(question_starts):
            start_idx = qs["index"]
            end_idx = (
                question_starts[i + 1]["index"]
                if i + 1 < len(question_starts)
                else len(lines)
            )

            group_lines = lines[start_idx:end_idx]
            y_min = min(l["y"] for l in group_lines) if group_lines else qs["y"]
            y_max = max(l["y"] for l in group_lines) if group_lines else qs["y"] + 100

            # 高度太小说明识别错了，强制补到最小高度，防止裁出细条
            if y_max - y_min < MIN_QUESTION_HEIGHT:
                y_max = y_min + MIN_QUESTION_HEIGHT

            question_groups.append({
                "number": qs["number"],
                "y_min": y_min,
                "y_max": y_max,
                "line_count": len(group_lines),
            })

        # ---------- 步骤 D：裁剪 + 逐题二次 OCR ----------
        # 注意：直接用传入的 processed_image，不再重复读盘
        img_height = processed_image.shape[0]
        img_width = processed_image.shape[1]

        all_results = []
        for i, qg in enumerate(question_groups):
            qno = qg["number"]
            logger.info("--- 第 %d/%d 题 (题号 %d, Y=%d~%d, %d行) ---",
                       i + 1, len(question_groups), qno,
                       qg["y_min"], qg["y_max"], qg["line_count"])

            # 上下各留 3px 余量，防止切掉文字边缘
            y1 = max(0, qg["y_min"] - 3)
            y2 = min(img_height, qg["y_max"] + 3)
            crop = processed_image[y1:y2, 0:img_width]

            # 保存裁剪图，方便调试
            sub_path = TEMP_DIR / "question_{:03d}.jpg".format(qno)
            OCRService._imwrite_safe(sub_path, crop)
            logger.info("   裁剪图: %s (%dx%d)", sub_path, crop.shape[1], crop.shape[0])

            # 对裁剪图做二次 OCR（小图识别率更高）
            sub_result = process_paddle_ocr_with_confidence(str(sub_path))
            sub_result["question_number"] = qno
            all_results.append(sub_result)

            logger.info("   识别行数: %d, 置信度: %.4f",
                       sub_result["total_lines"], sub_result["avg_confidence"])

        logger.info("🔗 合并 %d 道题目的识别结果...", len(all_results))
        return OCRService._merge_question_results(all_results, original_filename)

    # ============================================================
    # 结果合并
    # ============================================================
    @staticmethod
    def _merge_question_results(
        question_results: List[Dict],
        original_filename: Optional[str] = None
    ) -> Dict[str, Any]:
        """把每道题的独立结果合并成一份响应体"""
        all_texts = []
        all_confidences = []
        question_summary = []
        questions: List[Dict[str, Any]] = []

        for qr in question_results:
            question_no = qr.get("question_number", 0)
            # 兜底：个别路径（整图识别）不返回题号，用"整页"代替 0
            number_text = str(question_no) if question_no else "整页"
            text = qr.get("text", "").strip()
            confidence = qr.get("avg_confidence", 0.0)

            formatted = OCRService._format_question_text(number_text, text, confidence)
            all_texts.append(formatted)
            all_confidences.append(confidence)

            question_summary.append({
                "number": number_text,
                "confidence": round(confidence, 4),
                "text_length": len(text),
                "text_preview": text[:100] + "..." if len(text) > 100 else text
            })

            # 统一成与阿里云引擎一致的题目结构，供上层（API / 批改 / 题库）直接使用
            # 本地引擎不做手写识别，handwriting_text 留空，由上层按"未作答"处理
            questions.append({
                "global_id": "p0_q%s" % number_text,
                "number": number_text,
                "original_number": number_text,
                "number_adjusted": False,
                "type": "未知",
                "content": text,
                "options": [],
                "handwriting_text": "",
                "student_answer": None,
                "score": None,
                "crop_path": None,
                "has_figure": False,
            })

        avg_confidence = sum(all_confidences) / len(all_confidences) if all_confidences else 0.0
        quality = OCRService._assess_quality(avg_confidence)

        logger.info("✅ 结果合并完成")
        logger.info("   总题目数: %d", len(question_results))
        logger.info("   整体置信度: %.4f", avg_confidence)
        logger.info("   质量等级: %s", quality["level"])

        return {
            "success": True,
            "text": "\n\n".join(all_texts),
            "formatted_text": "\n\n".join(all_texts),
            "file_name": original_filename or "merged_questions",
            "engine": "PaddleOCR-VL",
            "message": "识别完成，共 %d 道题目" % len(question_results),
            "confidence": {
                "avg": round(avg_confidence, 4),
                "min": round(min(all_confidences), 4) if all_confidences else 0.0,
                "per_question": [round(c, 4) for c in all_confidences]
            },
            "total_questions": len(question_results),
            "questions": questions,
            "quality": quality,
            "question_summary": question_summary,
            "preprocessing_applied": True,
            "split_questions": True
        }

    # ============================================================
    # 文本格式化 / 质量评估 / 错误响应 / 清理
    # ============================================================
    @staticmethod
    def _format_question_text(question_no: int, text: str, confidence: float) -> str:
        """给一道题的识别文本套上分隔线和题号"""
        if not text or not text.strip():
            return "📝 第 {} 题：未识别到内容 (置信度: {:.1f}%)".format(
                question_no, confidence * 100
            )

        lines = [
            "─" * 50,
            "📝 第 {} 题 (置信度: {:.1f}%)".format(question_no, confidence * 100),
            "─" * 50,
            text.strip()
        ]
        return "\n".join(lines)

    @staticmethod
    def _assess_quality(avg_confidence: float) -> Dict[str, Any]:
        """根据平均置信度映射到质量等级和操作建议"""
        thresholds = OCRService.CONFIDENCE_THRESHOLDS

        if avg_confidence >= thresholds["excellent"]:
            return {
                "level": "excellent",
                "score": round(avg_confidence, 4),
                "description": "识别质量优秀，文字清晰准确",
                "suggestion": "无需人工校对，可直接使用"
            }
        elif avg_confidence >= thresholds["good"]:
            return {
                "level": "good",
                "score": round(avg_confidence, 4),
                "description": "识别质量良好，大部分文字准确",
                "suggestion": "建议快速浏览确认，重点检查数字和符号"
            }
        elif avg_confidence >= thresholds["acceptable"]:
            return {
                "level": "acceptable",
                "score": round(avg_confidence, 4),
                "description": "识别质量一般，部分文字可能有误",
                "suggestion": "建议仔细校对，尤其注意形近字和标点"
            }
        elif avg_confidence >= thresholds["poor"]:
            return {
                "level": "poor",
                "score": round(avg_confidence, 4),
                "description": "识别质量较差，较多文字可能有误",
                "suggestion": "建议人工校对或更换更清晰的图片重新识别"
            }
        else:
            return {
                "level": "unreliable",
                "score": round(avg_confidence, 4),
                "description": "识别质量不可靠，结果仅供参考",
                "suggestion": "建议检查图片清晰度，或使用云端高精度OCR重新识别"
            }

    @staticmethod
    def _error_response(file_name: str, error_message: str) -> Dict[str, Any]:
        """生成标准错误响应"""
        logger.error("生成错误响应: %s", error_message)
        return {
            "success": False,
            "text": "",
            "formatted_text": "",
            "file_name": file_name,
            "engine": OCR_ENGINE,
            "message": "识别失败: %s" % error_message,
            "confidence": {"avg": 0, "min": 0},
            "total_lines": 0,
            "total_questions": 0,
            "questions": [],
            "quality": OCRService._assess_quality(0),
            "preprocessing_applied": False,
            "split_questions": False
        }

    @staticmethod
    def _cleanup_temp_dir():
        """按配置清理临时目录中的所有文件"""
        if not config.CLEANUP_TEMP_FILES:
            return
        if TEMP_DIR.exists():
            try:
                for file in TEMP_DIR.glob("*"):
                    if file.is_file():
                        file.unlink()
                TEMP_DIR.rmdir()
            except Exception as e:
                logger.warning("清理临时目录失败: %s", str(e))
