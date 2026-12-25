"""火山引擎 OCR 服务：切题 API + Seed 独立答题卡 + DeepSeek 题目材料补全。"""
from __future__ import annotations

import base64
import io
import re
import time
import uuid
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, List, Optional

import cv2
import numpy as np
from PIL import Image, ImageDraw

from app.core.config import config
from app.core.logger import logger
from app.service.ocr import image_crops, question_blocks
from app.service.ocr.choice_answers import CHOICE_TYPES, normalize_question_type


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
    """火山 OCR 服务门面；不实例化，全部为静态方法。"""

    QUESTION_PATTERN = question_blocks.QUESTION_PATTERN
    _encode_crop_to_png_bytes = staticmethod(image_crops._encode_crop_to_png_bytes)
    _encode_crop_to_base64 = staticmethod(image_crops._encode_crop_to_base64)
    _safe_imread = staticmethod(image_crops._safe_imread)

    @staticmethod
    def _make_crop_batch_dir(subject: str) -> Path:
        """创建本次识别的切片归档目录。"""
        safe_subject = re.sub(r"[^0-9A-Za-z_-]", "", str(subject)) or "unknown"
        batch_name = "%s_%s_%s" % (
            datetime.now().strftime("%Y%m%d_%H%M%S"), safe_subject, uuid.uuid4().hex[:6],
        )
        batch_dir = Path(config.ocr.OCR_CROP_DIR) / batch_name
        batch_dir.mkdir(parents=True, exist_ok=True)
        logger.info("📁 切片归档目录: %s", batch_dir)
        return batch_dir

    @staticmethod
    def _imwrite_safe(path, image) -> bool:
        """保存图片，兼容中文/任意 Unicode 路径。"""
        try:
            target = Path(path)
            ext = target.suffix or ".png"
            ok, buf = cv2.imencode(ext, image)
            if not ok:
                return False
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(buf.tobytes())
            return True
        except Exception as error:
            logger.warning("图片写入失败 %s: %s", path, error)
            return False

    @staticmethod
    def _imread_oriented(path):
        """Read a page and apply EXIF orientation before the cut provider sees it."""
        image, _ = OCRService._safe_imread(path)
        if image is None:
            return image
        try:
            from app.service.ocr.page_normalizer import exif_rotate
            return exif_rotate(image, path)
        except Exception as error:  # orientation is best-effort; never break recognition
            logger.warning("图片方向归一化失败 path=%s error=%s", path, type(error).__name__)
            return image

    @staticmethod
    def _recognize_with_seed(image_paths, *, split_questions=True, subject="", enable_handwriting=True,
                             token_collector=None):
        """按现有批改结果结构汇总本地/火山切题与 Seed 答题卡结果。

        原卷切题由 recognition_router 本地优先、失败回落火山；定位框对应的
        原图切片必须落盘，否则批改结果只能显示“未取得题目切片”。独立答题卡
        仍走 Seed 的结构化整页识别。

        Args:
            image_paths: 按页顺序排列的图片路径列表。
            split_questions: True=原卷切题；False=独立答题卡整页答案识别。
            subject: 学科标识，用于批次目录命名与图形描述提示词。
            enable_handwriting: 是否识别手写作答（保留接口兼容）。
            token_collector: Token 用量收集器（可选）。

        Returns:
            试卷模式返回 {"success", "engine", "questions", "page_diagnostics",
            "failed_pages", "total_questions"}；答题卡模式返回
            {"success", "engine", "method", "answer_text", "answer_pages",
             "answer_page_failures", "total_lines"}。

        副作用：调用火山切题/Seed 接口（计费）、写题目切片文件；单页失败
            只记录 warning 并进入 failed_pages，不向上抛异常。
        """
        if not split_questions:
            from app.service.ocr.volcengine_seed import recognize as seed_recognize
            from app.service.ocr.answer_card_layout import card_answer_line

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
                    image = OCRService._imread_oriented(path)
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
                            page_answers.append(card_answer_line(number, answer))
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
        route_records = []
        crop_dir = OCRService._make_crop_batch_dir(f"{subject}_volcengine")
        # split_questions 表示原卷切题；答题卡走整页答案结构化识别。
        # 原卷+独立答题卡场景会把 enable_handwriting=False 传给原卷，不能据此
        # 把原卷误标成答题卡。
        page_kind = "试卷" if split_questions else "答题卡"
        for page_index, path in enumerate(image_paths):
            page_start = len(questions)
            page_started = time.monotonic()
            logger.info("试卷页面识别开始 page=%d/%d page_kind=%s",
                        page_index + 1, len(image_paths), page_kind)
            try:
                image = OCRService._imread_oriented(path)
                if image is None:
                    raise ValueError("image_read_failed")
                # 本地 Qwen+PaddleOCR 优先；本地不可用/拥堵/超时回落火山 EduQuestionCut。
                from app.service.ocr.recognition_router import route_cut_page
                encoded = OCRService._encode_crop_to_png_bytes(image)
                if not encoded:
                    raise ValueError("image_encode_failed")
                cut_started = time.monotonic()
                cut_result = route_cut_page(
                    encoded, cut_type="homework_mark", page_index=page_index, purpose="paper"
                )
                cut_provider = cut_result.get("cut_provider") or "volcengine"
                page_questions = cut_result.get("questions") or []
                route_records.append({
                    "page": page_index + 1,
                    "provider": cut_provider,
                    "route": cut_result.get("cut_route"),
                    "reason": cut_result.get("cut_route_reason"),
                    "questions": len(page_questions),
                })
                logger.info("试卷整页切题完成 page=%d 题数=%d provider=%s route=%s reason=%s 耗时=%dms",
                            page_index + 1, len(page_questions), cut_provider,
                            cut_result.get("cut_route"), cut_result.get("cut_route_reason"),
                            (time.monotonic() - cut_started) * 1000)
                for question_index, question in enumerate(page_questions, 1):
                    question.setdefault("page_index", page_index)
                    question.setdefault("recognition_provider", cut_provider)
                    question.setdefault("recognition_route", cut_result.get("cut_route"))
                    if cut_result.get("cut_route_reason"):
                        question.setdefault("recognition_route_reason", cut_result["cut_route_reason"])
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
                if not route_records or route_records[-1].get("page") != page_index + 1:
                    route_records.append({
                        "page": page_index + 1, "provider": "unknown", "route": "failed",
                        "reason": type(error).__name__, "questions": 0,
                    })
                logger.warning("试卷识别失败 page=%d error=%s 耗时=%dms", page_index + 1,
                               type(error).__name__, (time.monotonic() - page_started) * 1000)
            # 整页切题异常或 0 题时都记录失败页；不做任何其他供应商兜底。
            if len(questions) == page_start and (not failed_pages or failed_pages[-1] != page_index + 1):
                failed_pages.append(page_index + 1)
                page_diagnostics.append({"page": page_index + 1, "reason": "empty_cut_result"})
            logger.info("试卷页面识别结束 page=%d 本页题数=%d 累计题数=%d 耗时=%dms",
                        page_index + 1, len(questions) - page_start, len(questions),
                        (time.monotonic() - page_started) * 1000)
        detailed_providers = {record["provider"] for record in route_records
                              if record.get("provider") not in (None, "unknown")}
        if not detailed_providers:
            engine = "volcengine"
        elif len(detailed_providers) == 1:
            engine = "volcengine" if "volcengine" in detailed_providers else "local"
        else:
            engine = "mixed"
        return {"success": bool(questions), "engine": engine,
                "questions": questions, "page_diagnostics": page_diagnostics,
                "failed_pages": failed_pages, "total_questions": len(questions),
                "recognition_routes": route_records,
                "recognition_providers": sorted(detailed_providers)}

    @staticmethod
    def recognize(
            image_paths: List[str] = None,
            image_path: str = None,
            subject: str = "JHighSchool_Math",
            has_figure: bool = False,
            engine: str = None,
            split_questions: bool = True,
            original_filename: Optional[str] = None,
            enable_handwriting: bool = True,
            token_collector=None,
            runtime_settings=None,
            native_grading=False,
            defer_crop_recovery=False,
            progress_callback=None,
            **kwargs,
    ) -> Dict[str, Any]:
        """OCR 识别入口：原卷切题按 OCR_CUT_ROUTE 本地优先/火山兜底，答题卡走 Seed。"""
        if image_path and not image_paths:
            image_paths = [image_path]
        if not image_paths:
            raise ValueError("必须提供 image_paths 或 image_path")
        if engine is not None and engine != "volcengine":
            raise ValueError("仅支持火山引擎 OCR 链路")
        logger.info("OCR 识别开始 engine=volcengine 页数=%d 切题=%s 手写=%s",
                    len(image_paths), split_questions, enable_handwriting)
        return OCRService._recognize_with_seed(
            image_paths, split_questions=split_questions,
            subject=subject, enable_handwriting=enable_handwriting,
            token_collector=token_collector,
        )
