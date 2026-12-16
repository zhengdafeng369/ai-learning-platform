"""独立 OCR 链路适配层：只共享本地版面几何与结果格式，不共享各供应商实现。

【职责】
把百度的整页/切片结果、阿里云（百炼）的整页坐标与切片转写、千问网页版/百炼视觉的
整页转写统一成同一套 question 结构，供上层批改直接使用。

【链路】
- baidu：整页含位置 OCR 定位题号，再逐切片复核；
- aliyun：RecognizeAdvanced 定位 + 精细版结构化辅助，再逐切片转写；
- dashscope / qwen_web：视觉模型整页转写 + 原图核对。

【失败行为】
单页定位失败抛异常由上层决定是否兜底；单题切片转写失败只记录 warning，
并把该题清空为待复核（REVIEW），不发布未经核对的文本或图片。
"""

import json
import re
import time
from concurrent.futures import ThreadPoolExecutor
from io import BytesIO

import cv2
import numpy as np

from app.core.config import config
from app.core.logger import logger
from app.service.ocr.answer_card_layout import card_answer_line, spatial_card_text
from app.service.ocr.inline_structures import STRUCTURE_PROMPT, STRUCTURE_VERIFY, attach_structures
from app.service.ocr.provider_diagnostics import record_failure
from app.service.ocr.aliyun_vision.ocr_sdk import build_ocr_client, measured_ocr
from app.service.ocr.aliyun_vision.parser import _strip_options_from_stem, detect_question_type
from app.service.ocr.aliyun_vision.settings import AliyunSettings
from app.service.ocr.aliyun_vision.vision_api import parse_json_response
from app.service.ocr.aliyun_vision.choice_recovery import complete_options
from app.service.ocr.page_layout import REVIEW, aliyun_lines, baidu_lines, bind_page_questions, page_gutter
from app.service.ocr.scoring import section_scores
from app.service.ocr.question_blocks import choice_handwriting
from app.service.ocr.qwen_web import enabled as web_recovery_enabled, request_json as _web_vision
from app.service.ocr.task.constants import ALIYUN_SUBJECT_MAP
from app.service.ocr.intelligent_routing import route as decide_recognition_route

ROUTES = ("baidu", "aliyun", "dashscope")
OPTION = re.compile(r"^\s*(?:\$\$\s*)?([A-H])\s*[.．、)]\s*(.+)")
LETTER = re.compile(r"(?:(?<=[=＝）)])\s*|\s+)([A-D]{1,4})\s*$")
NEXT_PAGE = re.compile(r"续见下页|下页续|续下页|转下页|见下页续|接下页")
FIGURE_OR_TABLE = re.compile(r"如图|下图|图中|示意图|直方图|分布图|下表|表中|表内|表格")


def _aliyun(operation, image, collector, **params):
    """调用阿里云 OCR 的一个具体接口，并统一处理错误码与 JSON 解析。

    Args:
        operation: 接口名（RecognizeAdvanced / RecognizeEduPaperStructed / RecognizeHandwriting）。
        image: 已编码的图片字节（png/jpg）。
        collector: Token 用量收集器。
        **params: 透传给 SDK 请求对象的参数。

    Returns:
        接口 Data 字段解析出的 JSON 字典。

    Raises:
        ValueError: 凭证缺失、返回码非成功、或 Data 不是有效 JSON。
        RuntimeError: 由 measured_ocr/record_failure 抛出的上游失败。

    副作用：调用外部计费接口；成功打印耗时，失败打印异常类型与耗时（不打印凭证）。
    """
    started = time.monotonic()
    logger.info("阿里云 OCR 调用开始 operation=%s", operation)
    account = config.alibaba_cloud
    if not account.ACCESS_KEY_ID or not account.ACCESS_KEY_SECRET:
        logger.warning("阿里云 OCR 调用跳过 operation=%s reason=credentials_missing", operation)
        raise ValueError("阿里云 OCR 凭证未配置")
    sdk, runtime, models = build_ocr_client(account.ACCESS_KEY_ID, account.ACCESS_KEY_SECRET)
    snake_case = {
        "RecognizeAdvanced": "recognize_advanced",
        "RecognizeEduPaperStructed": "recognize_edu_paper_structed",
        "RecognizeHandwriting": "recognize_handwriting",
    }[operation]
    runtime.connect_timeout, runtime.read_timeout = 4000, 12000
    runtime.autoretry = False
    request = getattr(models, operation + "Request")(body=BytesIO(image), **params)
    response = measured_ocr(getattr(sdk, snake_case + "_with_options"), request, runtime, collector, operation)
    payload = response.body.to_map()
    if str(payload.get("Code", "200")).lower() not in ("200", "success", "ok"):
        logger.warning("阿里云 OCR 调用失败 operation=%s code=%s 耗时=%dms", operation,
                       payload.get("Code"), (time.monotonic() - started) * 1000)
        raise ValueError(record_failure("阿里云 OCR", operation, status=getattr(response, "status_code", None),
                                        code=payload.get("Code"), reason=payload.get("Message"),
                                        request_id=payload.get("RequestId")))
    try:
        data = json.loads(payload["Data"])
    except (KeyError, TypeError, ValueError):
        logger.warning("阿里云 OCR 响应缺少 Data JSON operation=%s 耗时=%dms", operation,
                       (time.monotonic() - started) * 1000)
        raise ValueError(record_failure("阿里云 OCR", operation, reason="响应缺少有效的 Data JSON",
                                        request_id=payload.get("RequestId"))) from None
    logger.info("阿里云 OCR 调用完成 operation=%s 耗时=%dms", operation,
                (time.monotonic() - started) * 1000)
    return data


def _aliyun_structured(image, collector, subject):
    """读取阿里云精细版结构化结果（同线路的辅助证据）。

    Args:
        image: 已编码的图片字节。
        collector: Token 用量收集器。
        subject: 学科标识（映射成阿里云学科编码，未知时用 default）。

    Returns:
        结构化结果字典；该接口到期（OcrServiceExpired）时返回空字典。

    副作用：调用外部计费接口；接口到期只记录 warning 并降级，不抛异常。
    """
    # 精细版是同一线路的辅助证据。该接口到期时，保留已获得的原页坐标
    # 和既有的切片手写补读，避免把可定位的整页直接丢给浏览器兜底。
    try:
        return _aliyun("RecognizeEduPaperStructed", image, collector,
                       subject=ALIYUN_SUBJECT_MAP.get(subject.lower(), "default"))
    except RuntimeError as error:
        if "OcrServiceExpired" not in str(error):
            raise
        logger.warning("阿里云精细版结构化识别已到期，继续使用同线路坐标和局部补读")
        return {}


def _vision(image, prompt, stage, collector, limit):
    """调用百炼视觉模型并按 JSON 解析返回。

    Args:
        image: 图片 data URL（base64，禁止写入日志）。
        prompt: 提示词。
        stage: 计费与日志阶段名。
        collector: Token 用量收集器。
        limit: 输出 token 上限。

    Returns:
        解析后的 JSON 结果。

    Raises:
        ValueError: 视觉接口无可用结果或返回内容无法解析。

    副作用：调用外部计费接口；成功/失败均打印阶段名与耗时（不打印图片内容）。
    """
    from app.service.ocr.aliyun_vision.vision_api import call_vision_api
    started = time.monotonic()
    logger.info("百炼视觉调用开始 stage=%s limit=%d", stage, limit)
    try:
        parsed = parse_json_response(call_vision_api(config.alibaba_cloud.DASHSCOPE_API_KEY, {
            "model": AliyunSettings.VISION_MODEL,
            "messages": [{"role": "user", "content": [
                {"type": "text", "text": prompt},
                {"type": "image_url", "image_url": {"url": image}},
            ]}],
            "temperature": 0.1, "max_tokens": limit,
        }, timeout=25, token_collector=collector, stage=stage))
    except Exception as error:
        logger.warning("百炼视觉调用失败 stage=%s error=%s 耗时=%dms", stage, type(error).__name__,
                       (time.monotonic() - started) * 1000)
        raise
    logger.info("百炼视觉调用完成 stage=%s 耗时=%dms", stage, (time.monotonic() - started) * 1000)
    return parsed


def _snap_title(column, top):
    """Refine approximate visual Y to an ink component near the column margin."""
    height, width = column.shape[:2]
    radius = max(12, round(height * .032))
    upper, lower = max(0, top - radius), min(height, top + radius)
    left = column[upper:lower, :max(16, round(width * .22))]
    gray = cv2.cvtColor(left, cv2.COLOR_BGR2GRAY)
    _, _, components, _ = cv2.connectedComponentsWithStats((gray < 145).astype(np.uint8))
    candidates = [(int(x), upper + int(y)) for x, y, w, h, area in components[1:]
                  if height * .004 < h < height * .035 and w <= width * .055 and area >= 8]
    if not candidates:
        return top
    first_x = min(x for x, _ in candidates)
    return min((y for x, y in candidates if x <= first_x + width * .015), key=lambda y: abs(y - top))


def _vision_page(image, encode, collector, vision=_vision):
    """用视觉模型定位每栏的印刷题号，并推断分值栏目规则。

    归一化 Y 以整页高度为基准；栏内题号再向墨迹连通域吸附，避免切掉题号。

    Args:
        image: 整页图像（numpy 数组）。
        encode: 图片编码函数（整页或单栏 → data URL / bytes）。
        collector: Token 用量收集器。
        vision: 视觉调用实现（默认百炼，兜底时传千问网页版）。

    Returns:
        (questions, rules)：按页绑定的题目列表与分值规则列表。

    Raises:
        ValueError: 模型未返回可校验的题号/坐标。

    副作用：每栏一次外部视觉调用（计费）。
    """
    started = time.monotonic()
    height, width = image.shape[:2]
    gutter = page_gutter(image)
    columns = [(0, gutter), (gutter, width)] if gutter else [(0, width)]
    logger.info("视觉整页题号定位开始 栏数=%d 页图=%dx%d", len(columns), width, height)
    lines, rules = [], []
    for left, right in columns:
        column = image[:, left:right]
        data = vision(encode(column), (
            "这是一页试卷的一个栏。只定位每道大题的印刷题号行，忽略小问、选项、学生笔迹、页码。"
            "用 0–1000 归一化纵坐标，全图最上方为0、最下方为1000。"
            "逐题报告题号、题号首行印刷墨迹上边 y_top 和下边 y_bottom，不要报作答区域。"
            "同时逐字转写本栏印刷的分值栏目说明和满分文字，记录每条说明后第一个印刷题号；无说明返回空列表。"
            '返回 JSON {"questions":[{"number":1,"y_top":120,"y_bottom":135}],'
            '"headers":[{"text":"一、选择题……","first_question":1}]}。'
        ), "vision_page_layout", collector, 1300)
        questions = data.get("questions") if isinstance(data, dict) else None
        if not isinstance(questions, list) or not questions:
            raise ValueError("视觉识别未返回可校验的整页题号")
        headers = data.get("headers")
        if isinstance(headers, list):
            seen = {anchor.get("number") for anchor in questions if isinstance(anchor, dict)
                    and type(anchor.get("number")) is int}
            for heading in headers:
                if isinstance(heading, dict) and isinstance(heading.get("text"), str):
                    first = heading.get("first_question")
                    anchors = [(first, 1)] if type(first) is int and first in seen else []
                    rules.extend(section_scores([(heading["text"], 0)], anchors))
        for anchor in questions:
            if not isinstance(anchor, dict):
                raise ValueError("百炼返回无效题号")
            number, top, bottom = (anchor.get(key) for key in ("number", "y_top", "y_bottom"))
            if not all(type(value) is int for value in (number, top, bottom)) or not (
                    1 <= number <= 999 and 0 <= top < bottom <= 1000):
                raise ValueError("百炼返回无效题号或坐标")
            # The scoped transcription verifies the title independently. Include
            # some space above the estimate so an approximate box cannot clip it.
            estimated = round(top * height / 1000)
            start = max(0, _snap_title(column, estimated) - round(height * .005))
            end = min(height, start + max(1, round((bottom - top) * height / 1000)))
            lines.append((left + 1, start, left + 2, end, f"{number}. 定位"))
    logger.info("视觉整页题号定位完成 题号数=%d 规则数=%d 耗时=%dms", len(lines), len(rules),
                (time.monotonic() - started) * 1000)
    return bind_page_questions([], lines, width, height, gutter), rules


def _aliyun_page(image, encode_bytes, collector, subject="Math"):
    """用阿里云整页 OCR 定位题号，并用精细版结构化结果补全题号行。

    Args:
        image: 整页图像（numpy 数组）。
        encode_bytes: 图片编码函数（整页 → 字节）。
        collector: Token 用量收集器。
        subject: 学科标识（决定精细版结构化接口的学科参数）。

    Returns:
        (questions, rules)：按页绑定的题目列表（含 page_region）与分值规则。

    Raises:
        ValueError: 阿里云 OCR 未返回原图坐标。

    副作用：调用 1~2 次阿里云外部接口（计费）。
    """
    started = time.monotonic()
    height, width = image.shape[:2]
    logger.info("阿里云整页定位开始 页图=%dx%d subject=%s", width, height, subject)
    encoded = encode_bytes(image)
    raw = _aliyun("RecognizeAdvanced", encoded, collector)
    lines = aliyun_lines(raw, width, height)
    if not lines:
        raise ValueError("阿里云 OCR 未返回原图坐标")
    layout = _aliyun_structured(encoded, collector, subject)
    blocks = _structured_blocks(layout) if (layout.get("width"), layout.get("height")) == (width, height) else []
    lines = _complete_aliyun_title_lines(lines, blocks)
    gutter = page_gutter(image)
    questions = bind_page_questions([], lines, width, height, gutter)
    # OCR boxes can start a little inside the glyph. Adjust shared boundaries
    # together so adjacent regions remain disjoint.
    margin = round(height * .005)
    starts = {q["page_region"][:2] for q in questions if q.get("page_region")}
    for question in questions:
        region = question.get("page_region")
        if region:
            left, top, right, bottom = region
            adjacent = (left, bottom) in starts
            question["page_region"] = (left, max(0, top - margin), right, bottom - margin if adjacent else bottom)
    rules = []
    for left, right in ([(0, gutter), (gutter, width)] if gutter else [(0, width)]):
        anchors = [(int(q["number"]), q["page_region"][1]) for q in questions
                   if q.get("page_region") and q["page_region"][0] == left]
        local = sorted(((word, top) for x, top, _, _, word in lines if left <= x < right),
                       key=lambda line: line[1])
        rules.extend(section_scores(local, anchors))
    if blocks:
        for question in questions:
            region = question.get("page_region")
            if not region:
                continue
            left, top, right, bottom = region
            enclosed = [
                block for block in blocks if block.get("pos_list") and all(
                    left <= point["x"] <= right and top <= point["y"] <= bottom
                    for polygon in block["pos_list"] for point in polygon
                )
            ]
            if len(enclosed) == 1:
                question["_aliyun_block"] = enclosed[0]
    logger.info("阿里云整页定位完成 题目数=%d 规则数=%d 结构化块=%d 耗时=%dms",
                len(questions), len(rules), len(blocks), (time.monotonic() - started) * 1000)
    return questions, rules


def _structured_blocks(raw):
    """把精细版结构化的 part_info/subject_list 摊平成题块列表。"""
    return [q for part in raw.get("part_info", []) for q in part.get("subject_list", [])]


def _complete_aliyun_title_lines(lines, blocks):
    """用精细版题块确认题号行（只加"题号已确认"标记，正文仍从新边框重读）。"""
    titles = []
    for block in blocks:
        text = next((element.get("text") for element in block.get("element_list", [])
                     if element.get("type") == 0 and element.get("text")), "")
        title = _region_title(text)
        polygons = block.get("pos_list") or []
        if title and text[title.end():].strip() and polygons and polygons[0]:
            first = polygons[0]
            titles.append((title[2], min(p["x"] for p in first), max(p["x"] for p in first),
                           min(p["y"] for p in first), max(p["y"] for p in first)))
    completed = []
    for left, top, right, bottom, text in lines:
        number = re.fullmatch(r"([1-9]\d{0,2})\s*[.．、]", text)
        if number and sum(n == number[1] and x < right and end > left and y < bottom and lower > top
                          for n, x, end, y, lower in titles) == 1:
            # Attach only a marker. Material is read from the newly bounded region.
            text += " [题号已确认]"
        completed.append((left, top, right, bottom, text))
    return completed


def _aliyun_region(crop, encode, number, subject, handwriting, collector, block=None):
    """用阿里云接口转写单个题目切片（题干、选项、卷面作答）。

    Args:
        crop: 题目切片图像（numpy 数组）。
        encode: 图片编码函数（切片 → 字节）。
        number: 预期印刷题号。
        subject: 学科标识。
        handwriting: 是否读取卷面作答。
        collector: Token 用量收集器。
        block: 已定位的精细版题块；None 时对切片再调一次结构化接口。

    Returns:
        {content, options, handwriting_text, handwriting_status[, review_reason]}。

    Raises:
        ValueError: 题号不一致、切片包含多个题块、必需补读失败或印刷材料不完整。

    副作用：调用 1~3 次阿里云外部接口（计费）。
    """
    started = time.monotonic()
    crop_bytes = encode(crop)
    if block is None:
        raw = _aliyun_structured(crop_bytes, collector, subject)
        blocks = _structured_blocks(raw)
    else:
        blocks = [block]
    stems, options = [], {}
    answer = ""
    if len(blocks) > 1:
        raise ValueError("切片包含多个阿里云题块")
    for element in blocks[0].get("element_list", []) if blocks else []:
        text = (element.get("text") or "").strip()
        if not text:
            continue
        if match := OPTION.match(text):
            label, value = match.groups()
            options.setdefault(label, value.strip() if not text.startswith("$$") else "$$" + value.strip())
        elif element.get("type") == 0:
            stems.append(text)
    stem = "\n".join(stems)
    if not options and stem:
        stem, inline = _strip_options_from_stem(stem)
        options.update((option["label"], option["text"]) for option in inline)
    title = _region_title(stem)
    if title and int(title[2]) != int(number):
        raise ValueError("阿里云切片题号与定位不一致")
    if title and options and (match := LETTER.search(stem)):
        answer = match[1]
        stem = stem[:match.start()].rstrip()

    if not title or (options and len(options) < 4) or (handwriting and not answer):
        # This second pass is another API of the same OCR provider.
        handwriting_data = _aliyun("RecognizeHandwriting", crop_bytes, collector)
        height, width = crop.shape[:2]
        lines = sorted(aliyun_lines(handwriting_data, width, height), key=lambda line: (line[1], line[0]))
        first_option = min((line[1] for line in lines if OPTION.match(line[4])), default=height)
        if not title:
            printed = [line[4] for line in lines if line[1] < first_option]
            stem = " ".join(printed)
            if match := re.search(r"\s+\d*=([A-D]{1,4})$", stem):
                answer = match[1]
                stem = stem[:match.start()].rstrip() + "="
            title = _region_title(stem)
        for line in lines:
            if match := OPTION.match(line[4]):
                options.setdefault(match[1], match[2])
        if not answer and options and handwriting:
            marks = {match[1] for line in lines if line[1] < first_option
                     if (match := LETTER.search(line[4]))}
            if len(marks) == 1:
                answer = marks.pop()
            else:
                answer = _aliyun_margin_mark(crop, encode, lines, first_option, collector)

    if not title or int(title[2]) != int(number):
        raise ValueError("阿里云切片题号与定位不一致")
    stem = (title[1] or "") + stem[title.end():]
    ordered = [{"label": label, "text": value} for label, value in sorted(options.items())]
    expected = blocks[0].get("num_choices") if blocks else 0
    if not stem or (expected or options) and (
            not complete_options(ordered) or len(ordered) < (expected or 0)):
        raise ValueError("阿里云区域内印刷材料不完整")
    incomplete_equation = re.search(r"(?:[)）]|\$\$)\s*\n\s*0[，,。]", stem)
    material = dict(content=stem, options=ordered, handwriting_text=answer,
                    handwriting_status="ok" if answer else "unknown")
    if incomplete_equation:
        material["review_reason"] = "区域内印刷公式缺少运算符，待复核"
    logger.info("阿里云切片转写完成 question=%s 选项=%d 作答=%s 耗时=%dms",
                number, len(ordered), "有" if answer else "无", (time.monotonic() - started) * 1000)
    return material


def _region_title(stem):
    """匹配题干开头的印刷题号行；命中返回 match（group(2) 为题号），否则 None。"""
    return re.match(r"^\s*(\$\$\s*)?([1-9]\d{0,2})\s*[.．、]\s*", stem)


def _aliyun_margin_mark(crop, encode, lines, first_option, collector):
    """Read an isolated mark after the printed prompt with Aliyun handwriting OCR."""
    height, width = crop.shape[:2]
    candidates = [(x2, y1, y2) for _, y1, x2, y2, word in lines
                  if y1 < first_option and x2 > width * .72 and word.rstrip().endswith(("则", "为", "="))]
    if len(candidates) != 1:
        return ""
    right, top, bottom = candidates[0]
    line_height = bottom - top
    region = crop[max(0, top - line_height // 2):min(height, bottom + line_height // 2),
                  right:min(width, right + 2 * line_height)]
    if region.size == 0:
        return ""
    gray = cv2.cvtColor(region, cv2.COLOR_BGR2GRAY)
    _, black_ink = cv2.threshold(gray, 125, 255, cv2.THRESH_BINARY)
    _, labels, components, _ = cv2.connectedComponentsWithStats((black_ink == 0).astype(np.uint8))
    if len(components) < 2:
        return ""
    component = int(np.argmax(components[1:, cv2.CC_STAT_AREA])) + 1
    x, y, w, h, area = (int(value) for value in components[component])
    distractors = [size for index, (_, _, _, _, size) in enumerate(components)
                   if index not in (0, component)]
    if not line_height * .30 <= h <= line_height * 1.30 or area < 3 * max(distractors, default=1):
        return ""
    glyph = np.where(labels[y:y+h, x:x+w] == component, 0, 255).astype(np.uint8)
    zoomed = cv2.resize(glyph, None, fx=3, fy=3, interpolation=cv2.INTER_NEAREST)
    padded = cv2.copyMakeBorder(zoomed, 30, 30, 30, 30, cv2.BORDER_CONSTANT, value=255)
    data = _aliyun("RecognizeAdvanced", encode(padded), collector)
    value = "".join(word.get("word", "") for word in data.get("prism_wordsInfo", [])).strip()
    return value if re.fullmatch(r"[A-D]{1,4}", value) else ""


# Shared by whole-page, individual and composite image reads.
CHOICE_MARK_TRANSCRIPTION = (
    "选择题还要检查每个印刷选项旁的学生手写勾。单选一个清晰勾就抄为该选项字母；"
    "明确是多选题时抄下全部明确勾选的字母。排除印刷符号和明确划掉的选择。"
    "单选多勾、勾和另写答案不一致或更改后意图不明时返回 status=conflict 且 answer 为空。"
    "答题栏和选项旁都没有作答笔迹才可判空白。"
)
CHOICE_MARK_VERIFICATION = (
    "选择题核对每个选项旁的手写勾及答题栏。确认勾的位置和字母一一对应、排除印刷和明确划掉的标记。"
    "有冲突时只核验冲突，不能当作空白或猜出答案。"
)

def _vision_region(image, number, handwriting, collector, vision=_vision):
    """用视觉模型转写单个题目切片，并做结构校验。

    Args:
        image: 切片编码结果（data URL 或字节，由调用方 encode 决定）。
        number: 预期印刷题号。
        handwriting: 是否读取卷面作答（含选择题勾选核对）。
        collector: Token 用量收集器。
        vision: 视觉调用实现（默认百炼，千问兜底时传入网页版实现）。

    Returns:
        校验通过的题目材料字典（见 _validated_vision_material）。

    Raises:
        ValueError: 转写结构无效、题号不符或作答引用无效选项。

    副作用：调用一次外部视觉接口（计费）。
    """
    started = time.monotonic()
    data = vision(image, (
        f"这是一道题的原图切片，预期题号为{number}。先读印刷题号；如看不到、不同、"
        "包含另一个印刷题号或缺少题干或选项，complete 返回 false。忽略相邻小节标题或上题残余。逐字转写题干和全部印刷选项，逐字符核对印刷数字、符号；看不清就返回 false，不要解题或补造。"
        "手写答案与印刷严格分开，确无本题笔迹才写 blank，贴边裁断且明显来自相邻栏的笔迹不属于本题。拿不准写 unknown。"
        "若有图表，figure 字段只记录看得清的标注、关系、数据；无图表填空字符串。"
        "如果不需要卷面作答，answer 设为空字符串，status 设为 unknown。"
        + (CHOICE_MARK_TRANSCRIPTION if handwriting else "")
        + f"本次{'需要' if handwriting else '不需要'}卷面作答。返回 JSON "
        '{"number":1,"complete":true,"stem":"…","options":[{"label":"A","text":"…"}],'
        '"answer":"…","status":"ok|blank|unknown|conflict","figure":""}。'
    ), "vision_region_transcription", collector, 1600)
    material = _validated_vision_material(data, number)
    logger.info("视觉切片转写完成 question=%s 选项=%d 作答状态=%s 耗时=%dms", number,
                len(material.get("options") or []), material.get("handwriting_status"),
                (time.monotonic() - started) * 1000)
    return material


def _validated_vision_material(data, number):
    """校验视觉模型返回的切片转写，并归一化成统一的题目材料结构。

    Args:
        data: 模型返回的字典（含 complete / number / stem / options / answer / status / figure）。
        number: 预期题号。

    Returns:
        {content, options, handwriting_text, handwriting_status[, choice_mark_conflict,
         figure_description]}。

    Raises:
        ValueError: 题号或 complete 不符、结构无效、作答引用了无效选项。
    """
    if not isinstance(data, dict) or (data.get("complete") is not True or str(data.get("number")) != str(number)):
        raise ValueError("视觉切片内容或题号未通过核对")
    stem, options, answer, status, figure = (data.get(key) for key in ("stem", "options", "answer", "status", "figure"))
    if not all(isinstance(value, str) for value in (stem, answer, status)) or not stem.strip() or (
            not isinstance(options, list) or options and not complete_options(options)):
        raise ValueError("视觉切片转写结构无效")
    if status == "conflict" and options and not answer.strip():
        return dict(content=stem.strip(), options=options, handwriting_text="", handwriting_status="conflict",
                    choice_mark_conflict=True, figure_description=figure if isinstance(figure, str) else "")
    if status not in ("ok", "blank") or (status == "ok") != bool(answer.strip()):
        status, answer = "unknown", ""
    if options and status == "ok":
        labels = choice_handwriting(answer)
        if not labels or not set(labels) <= {option["label"] for option in options}:
            raise ValueError("视觉切片作答引用了无效选项")
        answer = labels
    return dict(content=stem.strip(), options=options, handwriting_text=answer.strip(),
                handwriting_status=status, figure_description=figure if isinstance(figure, str) else "")


def _gutter_from_baidu_titles(lines, width):
    """Use two distinct, side-by-side printed titles when pixel whitespace is weak."""
    titles = [(line, int(match[2])) for line in lines if (match := _region_title(line[4]))]
    cuts = [(left[2] + right[0]) // 2
            for left, first in titles for right, second in titles
            if first < second and left[0] < width * .30 and right[0] > width * .42
            and left[2] + width * .015 <= right[0]
            and max(left[1], right[1]) < min(left[3], right[3])]
    confident = [cut for cut in cuts if width * .42 <= cut <= width * .58]
    if confident and max(confident) - min(confident) <= width * .04:
        return sorted(confident)[len(confident) // 2]
    return None


def _gutter_from_continuation(lines, width, height):
    """右栏只有"(2)"续题、且左栏以"(1)"结束时，把页宽中点当作分栏线。"""
    split = width // 2
    right = sorted((line for line in lines if line[0] >= split), key=lambda line: line[1])
    if not right or right[0][1] >= height * .18 or not re.match(r"^[(（]2[)）]", right[0][4]):
        return None
    if any(_region_title(line[4]) for line in right):
        return None
    left = bind_page_questions([], lines, width, height, split)
    last = next((q for q in reversed(left) if q.get("page_region") and q["page_region"][0] == 0), None)
    if last and re.search(r"[(（]1[)）]", last["content"]):
        return split
    return None


def _bind_handwriting_overflow(questions, words, gutter, width, height):
    """把跨过分栏线的手写行归到左栏唯一那道题（同时从右栏排除）。"""
    left = [q for q in questions if q.get("page_region") and q["page_region"][0] == 0]
    right = [q for q in questions if q.get("page_region") and q["page_region"][0] == gutter]
    if len(left) != 1 or len(right) != 1:
        return
    # A line that starts well inside the left column remains its answer when
    # its end crosses the gutter below the printed prompts.
    rectangles = []
    for word in words:
        position = word.get("location") or {}
        if word.get("type") == "handwriting" and all(k in position for k in ("left", "top", "width", "height")):
            x, y = position["left"], position["top"]
            rectangles.append((x, y, x + position["width"], y + position["height"]))
    for x, y, end, bottom in rectangles:
        if (x < gutter * .65 and gutter + 4 < end <= width * .75 and
                max(height * .5, left[0]["page_region"][1]) < y < bottom <= left[0]["page_region"][3]
                and not any(gutter + width * .08 < rx < end and max(y, ry) < min(bottom, rb)
                            for rx, ry, _, rb in rectangles)):
            rect = (gutter, y, min(width, end + 8), bottom)
            left[0].setdefault("answer_overflow", []).append(rect)
            right[0].setdefault("excluded_overflow", []).append(rect)


def _baidu_page(image, encode, collector):
    """用百度含位置 OCR 定位整页题号，并补齐分栏、续题与分值规则。

    Args:
        image: 整页图像（numpy 数组）。
        encode: 图片编码函数（整页/单栏 → 字节）。
        collector: Token 用量收集器。

    Returns:
        (questions, rules)：题目列表（含 page_region / continuation_region）与分值规则。

    副作用：调用 1~3 次百度外部接口（计费）；含位置复核失败只记录 warning 降级。
    """
    started = time.monotonic()
    from app.service.ocr.baidu_ocr import analyze, request_ocr
    height, width = image.shape[:2]
    logger.info("百度整页定位开始 页图=%dx%d", width, height)
    encoded = encode(image)
    page = analyze(encoded, collector, layout=True)
    lines = baidu_lines(page, include_numbered_mixed=True)
    gutter = (page_gutter(image) or _gutter_from_baidu_titles(lines, width)
              or _gutter_from_continuation(lines, width, height))
    # A merged printed title can hide the second column from both whole-page endpoints.
    merged = re.compile(r"\D([1-9]\d{0,2})[.．、]\s*[(（]\d{1,2}分")
    if not gutter and any(line[2] - line[0] > width * .65
                          and (title := _region_title(line[4]))
                          and any(int(other) == int(title[2]) + 1 for other in merged.findall(line[4][title.end():]))
                          for line in lines):
        split = width // 2
        column_lines = []
        for start, end in ((0, split), (split, width)):
            column = analyze(encode(image[:, start:end]), collector, layout=True)
            column_lines.extend((x + start, top, right + start, bottom, word)
                                for x, top, right, bottom, word in baidu_lines(column, include_numbered_mixed=True))
        columns = bind_page_questions([], column_lines, width, height, split)
        if (len(columns) >= 2 and all(q.get("page_region") for q in columns)
                and {q["page_region"][0] for q in columns} == {0, split}):
            lines, gutter = column_lines, split
    initial = bind_page_questions([], lines, width, height, gutter)
    anchored = {question["number"] for question in initial if question.get("page_region")}
    try:
        accurate = baidu_lines(request_ocr("accurate", encoded, collector, max_attempts=1, read_timeout=12))
        extra = [line for line in accurate if (title := _region_title(line[4])) and title[2] not in anchored]
        if extra:
            existing_missing = {title[2] for line in extra if (title := _region_title(line[4]))}
            # Let the more precise endpoint replace a previously unresolved
            # anchor of the same number. All other primary text stays scoped.
            lines = [line for line in lines
                     if not (title := _region_title(line[4])) or title[2] not in existing_missing] + extra
    except RuntimeError as error:
        logger.warning("百度含位置复核不可用，保留已确认的原卷题号: %s", type(error).__name__)
    questions = bind_page_questions([], lines, width, height, gutter)
    if gutter:
        _bind_handwriting_overflow(questions, page.get("words_result") or [], gutter, width, height)
        right_lines = sorted((line for line in lines if line[0] >= gutter), key=lambda line: line[1])
        first = right_lines[0] if right_lines else None
        last_left = next((q for q in reversed(questions)
                          if q.get("page_region") and q["page_region"][0] == 0), None)
        if (first and last_left and first[1] < height * .18
                and re.match(r"^[(（]2[)）]", first[4])
                and re.search(r"[(（]1[)）]", last_left["content"])
                and not any(q.get("page_region", (0,))[0] == gutter for q in questions)):
            last_left["continuation_region"] = (gutter, max(0, first[1] - 12), width, height)
    rules = []
    for left, right in ([(0, gutter), (gutter, width)] if gutter else [(0, width)]):
        anchors = [(int(q["number"]), q["page_region"][1]) for q in questions
                   if q.get("page_region") and q["page_region"][0] == left]
        local = sorted(((word, top) for x, top, _, _, word in lines if left <= x < right),
                       key=lambda line: line[1])
        rules.extend(section_scores(local, anchors))
    logger.info("百度整页定位完成 题目数=%d 规则数=%d 分栏=%s 耗时=%dms", len(questions),
                len(rules), gutter, (time.monotonic() - started) * 1000)
    return questions, rules


def _baidu_region(image, encode, number, handwriting, collector):
    """用百度 OCR 转写单个题目切片（题干、选项、卷面作答）。

    Args:
        image: 题目切片图像（numpy 数组）。
        encode: 图片编码函数（切片 → 字节）。
        number: 预期印刷题号。
        handwriting: 是否读取卷面作答。
        collector: Token 用量收集器。

    Returns:
        {content, options, handwriting_text, handwriting_status, review_reason}。

    Raises:
        ValueError: 切片定位出的题号与预期不一致。

    副作用：调用一次百度外部接口（计费）。
    """
    started = time.monotonic()
    from app.service.ocr.baidu_ocr import analyze, page_choice_answers
    from app.service.ocr.question_blocks import choice_handwriting
    height, width = image.shape[:2]
    page = analyze(encode(image), collector, layout=True)
    questions = bind_page_questions([], baidu_lines(page, include_numbered_mixed=True), width, height)
    if len(questions) != 1 or questions[0]["number"] != str(number) or questions[0].get("review_reason"):
        raise ValueError("百度切片题号与定位不一致")
    question = questions[0]
    stem, options = question["content"], question["options"]
    has_labels = question["type"] in ("选择题", "单选题", "多选题")
    if has_labels and (not complete_options(options) or len(options) < 4):
        question["review_reason"] = "百度识别的选择题选项可能缺失，待复核"
    words = page.get("words_result") or []
    mixed_title = next((word for word in words if word.get("type") == "handwriting"
                        and (title := _region_title(word.get("words", ""))) and title[2] == str(number)), None)
    marks = [word["words"].strip() for word in words if word.get("type") == "handwriting"
             and word.get("words") and word is not mixed_title]
    answer = "\n".join(marks) if handwriting else ""
    if mixed_title:
        raw_title = mixed_title["words"]
        inline_answer = re.search(r"(?<=[=＝])\s*([A-H]{1,8})\s*$", raw_title)
        if has_labels and inline_answer and (printed_title := _region_title(raw_title)):
            if handwriting:
                answer = inline_answer[1]
            plain = raw_title[printed_title.end():inline_answer.start()].strip()
            stem = stem.replace(raw_title[printed_title.end():].strip(), plain, 1)
            # The formula endpoint preserves superscripts that the line OCR can flatten.
            if not re.search(r"[\u4e00-\u9fff]", plain):
                top = mixed_title["location"]["top"]
                line_height = mixed_title["location"]["height"]
                formulas = [formula["form_words"] for formula in page.get("formula_result", [])
                            if formula.get("form_words") and
                            abs(formula.get("form_location", {}).get("top", -1000) - top) <= line_height / 2]
                if len(formulas) == 1 and formulas[0].strip().endswith(inline_answer[1]):
                    stem = "$$" + formulas[0].strip()[:-len(inline_answer[1])].strip() + "$$"
        else:
            question["review_reason"] = "百度将首行标为印刷和手写混合，需核对原图"
    if handwriting and has_labels:
        answer = choice_handwriting(answer)
        if not answer:
            question["position"] = {"x": 0, "y": 0, "width": width, "height": height}
            answer = page_choice_answers([question], page, width).get(str(number), "")
    status = "ok" if answer else "unknown" if handwriting else None
    if (re.search(r"(?:[)）]|\$\$)\s*\n\s*0[，,。]", stem)
            or stem.count("(") != stem.count(")") or stem.count("（") != stem.count("）")):
        question["review_reason"] = "百度识别的公式符号不完整，待复核"
    logger.info("百度切片转写完成 question=%s 选项=%d 作答=%s 耗时=%dms", number,
                len(options), "有" if answer else "无", (time.monotonic() - started) * 1000)
    return dict(content=stem, options=options, handwriting_text=answer, handwriting_status=status,
                review_reason=question.get("review_reason"))


def read_region(route, image, number, subject, handwriting, collector, ocr_service, block=None):
    """按链路分发单个题目切片的转写。

    Args:
        route: 链路名（baidu / aliyun / dashscope / qwen_web / volcengine）。
        image: 题目切片图像（numpy 数组）。
        number: 预期印刷题号。
        subject: 学科标识。
        handwriting: 是否读取卷面作答。
        collector: Token 用量收集器。
        ocr_service: 提供 _encode_crop_to_png_bytes / _encode_crop_to_base64 的服务类。
        block: 已定位的阿里云精细版题块（可选）。

    Returns:
        题目材料字典（content / options / handwriting_text / handwriting_status 等）。

    Raises:
        ValueError: 未知链路，或 volcengine 被误用于逐区域转写。

    副作用：调用一次对应供应商的外部接口（计费）。
    """
    if route == "baidu":
        return _baidu_region(image, ocr_service._encode_crop_to_png_bytes, number, handwriting, collector)
    if route == "aliyun":
        return _aliyun_region(image, ocr_service._encode_crop_to_png_bytes, number, subject, handwriting, collector, block)
    if route == "dashscope":
        return _vision_region(ocr_service._encode_crop_to_base64(image), number, handwriting, collector)
    if route == "qwen_web":
        return _vision_region(ocr_service._encode_crop_to_base64(image), number, handwriting, collector, _web_vision)
    if route == "volcengine":
        # Seed 2.1 是整页语义切题链路，不做逐区域转写；页级入口已整体接管，
        # 走到这里说明调用方误用，抛出明确错误而非静默落到“未知 OCR 链路”。
        raise ValueError("火山引擎 Seed 链路不支持逐区域转写，请使用整页入口")
    raise ValueError("未知 OCR 链路")


def _needs_visual_material(material, subject):
    """判断百度切片结果是否需要用视觉模型复核（图表/公式/手写数学）。"""
    stem = material.get("content") or ""
    if material.get("options") or material.get("recognition_source") != "baidu":
        return False
    # Treat OCR marks as provisional for printed figures, incomplete formulas,
    # and handwritten mathematics where the composition carries meaning.
    return bool(re.search(r"如图|下图|图中|示意图|直方图|分布图|下表|表中", stem)
                or "math" in subject.lower())


def _aliyun_first_read(crop, number, subject, handwriting, collector, service, block, fallback):
    """阿里云首读，必要时用千问兜底同一道切片。

    Args:
        crop: 题目切片图像。
        number: 预期印刷题号。
        subject: 学科标识。
        handwriting: 是否读取卷面作答。
        collector: Token 用量收集器。
        service: OCR 服务类（提供编码方法）。
        block: 已定位的阿里云精细版题块（可选）。
        fallback: 是否允许千问兜底。

    Returns:
        题目材料字典；首读与兜底都失败时返回带 review_reason 的空材料（不抛异常）。

    副作用：调用阿里云、可能再调用一次千问（均计费）。
    """
    if not fallback:
        return read_region("aliyun", crop, number, subject, handwriting, collector, service, block=block)
    from app.service.ocr.recognition_fallback import material_valid, qwen_region

    material = None
    try:
        material = read_region("aliyun", crop, number, subject, handwriting, collector, service, block=block)
        if material_valid(material, handwriting) and (
                not FIGURE_OR_TABLE.search(material["content"]) or material.get("figure_description")):
            return material
    except Exception as error:
        logger.warning("阿里云首读失败 question=%s error=%s", number, type(error).__name__)
    try:
        return qwen_region(crop, number, subject, handwriting, collector, service)
    except Exception as error:
        logger.warning("阿里云题目千问兜底失败 question=%s error=%s", number, type(error).__name__)
        return {**(material or {"content": "", "options": [], "handwriting_text": "", "handwriting_status": "unknown"}),
                "review_reason": (material or {}).get("review_reason") or "阿里云首读及千问兜底未能确认，待复核"}


def _recognize_qwen_web_page(image, handwriting, collector, service, save_crop, page_index, subject):
    """用千问网页版整页转写，再用第二次调用对照原图核对。

    Args:
        image: 整页图像（numpy 数组）。
        handwriting: 是否读取卷面作答。
        collector: Token 用量收集器。
        service: OCR 服务类（提供编码方法）。
        save_crop: 切片保存回调 (题号, 像素) → 路径。
        page_index: 页序号（0 起）。
        subject: 学科标识（化学会追加结构图裁切与核对）。

    Returns:
        (questions, rules)：核对通过的题目列表与分值规则。

    Raises:
        ValueError: 转写结构无效、题号不唯一、内容过长或全部题目都未通过核对。

    副作用：至少两次外部视觉调用（计费），写题目切片文件。
    """
    started = time.monotonic()
    chemistry = "chem" in subject.lower() or "化学" in subject
    encoded = service._encode_crop_to_base64(image)
    logger.info("千问网页版整页转写开始 page=%d 手写=%s 化学=%s", page_index + 1, handwriting, chemistry)
    result = _web_vision(encoded, (
        "逐题转写这一页的印刷题目和全部选项，忽略小问编号、题头和页码，不解题。"
        "题号必须是实际可见的印刷大题号。box 用整幅图归一化坐标，顺序为左、上、右、下，范围 0–1000，"
        "框尽量包含本题题干、选项、图表和本题作答，不要混入其他题。"
        "不完整的题设 complete=false。figure 只记录原图可见的图表信息。"
        + ("单独逐字抄写本题手写作答。只有确认没有笔迹才用 blank，看不清用 unknown。"
           if handwriting else "不要读取学生笔迹，answer 为空，status 为 unknown。")
        + (CHOICE_MARK_TRANSCRIPTION if handwriting else "")
        + (STRUCTURE_PROMPT + "这里的当前题切片指该题 box 中的区域。" if chemistry else "")
        + '返回 JSON {"questions":[{"number":1,"complete":true,"stem":"…","options":[],'
          '"box":[0,100,500,300],"answer":"","status":"unknown","figure":""}],'
          '"headers":[{"text":"实际印刷的分值栏目或满分文字","first_question":1}]}。'
    ), "vision_page_transcription", collector, 6000)
    entries = result.get("questions")
    if not isinstance(entries, list) or not 0 < len(entries) <= 80:
        raise ValueError("千问网页版未返回有效的整页题目")
    candidates = {}
    duplicate = set()
    for entry in entries:
        if not isinstance(entry, dict) or type(entry.get("number")) is not int:
            continue
        number = entry["number"]
        if not 1 <= number <= 999:
            continue
        if number in candidates:
            duplicate.add(number)
        candidates[number] = entry
    for number in duplicate:
        candidates.pop(number)
    if not candidates:
        raise ValueError("千问网页版未返回唯一的印刷题号")
    headers = result.get("headers")
    candidate_text = json.dumps({"questions": list(candidates.values()), "headers": headers}, ensure_ascii=False)
    if len(candidate_text) > 48_000:
        raise ValueError("千问网页版整页转写过长，无法核验")
    verification = _web_vision(encoded, (
        "逐题重新对照原图核验下面的转写。仅收录题号、完整印刷题干、公式、选项、图表和范围框都与原图一致的编号。"
        + ("另外把手写作答一致的题号放入 verified_handwriting，原图对应作答区确实为空才认可 blank。" if handwriting else "忽略手写作答。")
        + (CHOICE_MARK_VERIFICATION if handwriting else "")
        + (STRUCTURE_VERIFY if chemistry else "")
        + '核对分值栏目和满分的印刷文字，无误时 headers_verified 才填 true。'
          '不要补写内容，返回 JSON {"verified_questions":[1,2],"verified_handwriting":[1],"headers_verified":false}。\n' + candidate_text
    ), "vision_page_verify", collector, 1000)
    confirmed = verification.get("verified_questions")
    if not isinstance(confirmed, list):
        raise ValueError("千问网页版未返回有效的原页核对结果")
    confirmed = {number for number in confirmed if type(number) is int}
    verified_handwriting = verification.get("verified_handwriting")
    if not isinstance(verified_handwriting, list):
        verified_handwriting = []
    verified_handwriting = {number for number in verified_handwriting if type(number) is int}
    height, width = image.shape[:2]
    questions = []
    for number, entry in sorted(candidates.items()):
        item = {"number": str(number), "original_number": str(number), "page_index": page_index,
                "global_id": f"qwen_web_p{page_index}_q{number}", "anchor_source": "qwen_web",
                "student_answer": None, "content": "", "options": [], "type": "未知",
                "review_reason": "千问网页版整页转写未通过原图核对", "handwriting_status": "unknown"}
        questions.append(item)
        if number not in confirmed:
            continue
        box = entry.get("box")
        if (not isinstance(box, list) or len(box) != 4 or not all(type(value) is int for value in box)
                or not (0 <= box[0] < box[2] <= 1000 and 0 <= box[1] < box[3] <= 1000)):
            continue
        left, top, right, bottom = (round(box[i] * (width if i % 2 == 0 else height) / 1000)
                                    for i in range(4))
        if right <= left or bottom <= top:
            continue
        try:
            material = _validated_vision_material(entry, number)
        except ValueError:
            continue
        stem = material["content"]
        if chemistry:
            try:
                material = attach_structures({**material, "structures": entry.get("structures")},
                                             image[top:bottom, left:right],
                                             lambda index, crop: save_crop(f"{number}_structure_{index}", crop))
            except ValueError as error:
                logger.warning("化学结构图裁切未通过 page=%d question=%s reason=%s", page_index + 1, number, error)
                continue
        figure = material.get("figure_description") or ""
        if NEXT_PAGE.search(stem) or (FIGURE_OR_TABLE.search(stem) and not figure):
            continue
        if not handwriting:
            material.update(handwriting_text="", handwriting_status=None, choice_mark_conflict=False)
        elif number not in verified_handwriting or material["handwriting_status"] not in ("ok", "blank", "conflict"):
            material.update(handwriting_text="", handwriting_status="unknown", answer_unconfirmed=True, choice_mark_conflict=False,
                            ocr_diagnostic="千问网页版未能从原图核实手写作答")
        crop_path = save_crop(number, image[top:bottom, left:right])
        kind = detect_question_type(stem, material["options"], stem)
        item.pop("review_reason")
        item.update(material, crop_path=crop_path, page_region=(left, top, right, bottom),
                    recognition_source="qwen", type=kind, has_figure=bool(figure),
                    figure_paths=material.get("figure_paths") or ([crop_path] if figure else []), use_figure_description=bool(figure),
                    table_expected=bool(re.search(r"下表|表中|表内|表格", stem)))
        if item["handwriting_text"]:
            item["student_answer"] = item["handwriting_text"]
            item["handwriting_source"] = "qwen_web:page"

    if not any(item.get("content") for item in questions):
        raise ValueError("千问网页版整页未取得通过原图核对的题目")
    rules = []
    if verification.get("headers_verified") is True and isinstance(headers, list):
        for heading in headers:
            if isinstance(heading, dict) and isinstance(heading.get("text"), str):
                start = heading.get("first_question")
                anchors = [(start, 1)] if type(start) is int and start in candidates else []
                rules.extend(section_scores([(heading["text"], 0)], anchors))
    logger.info("千问网页版整页转写完成 page=%d 候选=%d 核对通过=%d 规则数=%d 耗时=%dms",
                page_index + 1, len(candidates), len(confirmed),
                len(rules), (time.monotonic() - started) * 1000)
    return questions, rules


def recognize_page(route, image, subject, handwriting, collector, ocr_service, save_crop, page_index, *,
                   vision_fallback=False):
    """按链路识别一整页原卷，返回题目列表与分值规则。

    先整页定位题号（必要时用视觉模型兜底），再并发逐题转写切片；
    单题转写失败只清空该题材料并标为待复核，不影响同页其他题。

    Args:
        route: 链路名（baidu / aliyun / dashscope / qwen_web / volcengine）。
        image: 整页图像（numpy 数组）。
        subject: 学科标识。
        handwriting: 是否读取卷面作答。
        collector: Token 用量收集器。
        ocr_service: 提供编码方法（_encode_crop_to_png_bytes / _encode_crop_to_base64）的服务类。
        save_crop: 切片保存回调 (题号, 像素) → 路径。
        page_index: 页序号（0 起）。
        vision_fallback: 是否允许视觉模型整页/逐题兜底。

    Returns:
        (questions, rules)：题目列表与分值规则。

    Raises:
        ValueError: 整页未定位到印刷题号，或链路名未知。

    副作用：调用外部 OCR/视觉接口（计费），写题目切片文件。
    """
    started = time.monotonic()
    logger.info("原卷整页识别开始 route=%s page=%d 手写=%s", route, page_index + 1, handwriting)
    if route == "volcengine":
        from app.service.ocr.ocr_service import OCRService
        result = OCRService.recognize_seed_page(
            image, subject=subject, page_kind="试卷")
        questions = result.get("questions", [])
        if not questions:
            raise ValueError("原卷未定位到印刷题号")
        for index, q in enumerate(questions, 1):
            q.setdefault("page_index", page_index)
            q.setdefault("global_id", f"volcengine_p{page_index}_q{q.get('number', '')}")
            q.setdefault("anchor_source", "volcengine")
            position = q.get("position") or {}
            if all(key in position for key in ("x", "y", "width", "height")):
                left, top = max(0, int(position["x"])), max(0, int(position["y"]))
                right = min(image.shape[1], left + max(1, int(position["width"])))
                bottom = min(image.shape[0], top + max(1, int(position["height"])))
                if right > left and bottom > top:
                    q["crop_path"] = save_crop(str(q.get("number") or index), image[top:bottom, left:right].copy())
                    q["page_region"] = (left, top, right, bottom)
        return questions, []
    if route == "qwen_web":
        return _recognize_qwen_web_page(image, handwriting, collector, ocr_service, save_crop, page_index, subject)

    qwen_regions = {}
    aliyun_fallback = route == "aliyun" and vision_fallback and web_recovery_enabled()
    if route == "baidu":
        questions, rules = [], []
        for attempt in range(2):
            try:
                questions, rules = _baidu_page(image, ocr_service._encode_crop_to_png_bytes, collector)
                if questions:
                    break
            except Exception as error:
                logger.warning("百度整页定位失败 page=%d attempt=%d error=%s", page_index + 1,
                               attempt + 1, type(error).__name__)
        if web_recovery_enabled() and (
                not questions or any(not q.get("page_region") for q in questions)):
            try:
                alternatives, vision_rules = _vision_page(image, ocr_service._encode_crop_to_base64, collector, _web_vision)
                qwen_regions = {q["number"]: q["page_region"] for q in alternatives if q.get("page_region")}
                if not questions:
                    questions, rules = alternatives, vision_rules
                    for question in questions:
                        question["page_region"] = None  # Require verified scoped transcription.
            except Exception as error:
                logger.warning("千问整页兜底失败 page=%d error=%s", page_index + 1, type(error).__name__)
    elif route == "aliyun":
        try:
            questions, rules = _aliyun_page(image, ocr_service._encode_crop_to_png_bytes, collector, subject)
        except Exception:
            if not aliyun_fallback:
                raise
            questions, rules = [], []
        if aliyun_fallback and (not questions or any(not q.get("page_region") for q in questions)):
            try:
                alternatives, vision_rules = _vision_page(image, ocr_service._encode_crop_to_base64, collector, _web_vision)
                qwen_regions = {q["number"]: q["page_region"] for q in alternatives if q.get("page_region")}
                if not questions:
                    questions, rules = alternatives, vision_rules
                    for question in questions:
                        question["page_region"] = None
            except Exception as error:
                logger.warning("阿里云整页千问兜底失败 page=%d error=%s", page_index + 1, type(error).__name__)
    elif route == "dashscope":
        questions, rules = _vision_page(image, ocr_service._encode_crop_to_base64, collector)
    else:
        raise ValueError("未知 OCR 链路")
    if not questions:
        raise ValueError("原卷未定位到印刷题号")

    def transcribe(question):
        number = question["number"]
        region = question.setdefault("page_region", None)
        qwen_placement = region is None and number in qwen_regions
        if qwen_placement:
            region = qwen_regions[number]
        question.update(page_index=page_index, original_number=number,
                        global_id=f"{route}_p{page_index}_q{number}", anchor_source=route,
                        student_answer=None)
        if not region:
            return question
        left, top, right, bottom = region
        crop = image[top:bottom, left:right]
        overflow = question.pop("answer_overflow", [])
        if overflow:
            crop = np.pad(crop, ((0, 0), (0, max(box[2] for box in overflow) - right), (0, 0)),
                          constant_values=255)
            for x1, y1, x2, y2 in overflow:
                crop[y1-top:y2-top, x1-left:x2-left] = image[y1:y2, x1:x2]
        excluded = question.pop("excluded_overflow", [])
        if excluded:
            crop = crop.copy()
            for x1, y1, x2, y2 in excluded:
                crop[max(0, y1-top):max(0, y2-top), x1-left:x2-left] = 255
        try:
            continuation = question.get("continuation_region")
            if continuation:
                x1, y1, x2, y2 = continuation
                tail = image[y1:y2, x1:x2]
                tail_start = crop.shape[1] + 24
                combined = np.full((max(crop.shape[0], tail.shape[0]),
                                    tail_start + tail.shape[1], 3), 255, dtype=image.dtype)
                combined[:crop.shape[0], :crop.shape[1]] = crop
                combined[:tail.shape[0], tail_start:] = tail
                crop = combined
                from app.service.ocr.recognition_fallback import qwen_region
                material = qwen_region(crop, number, subject, handwriting, collector, ocr_service)
            elif qwen_placement:
                from app.service.ocr.recognition_fallback import qwen_region
                material = qwen_region(crop, number, subject, handwriting, collector, ocr_service)
                question.update(page_region=region, anchor_source="qwen")
                question.pop("review_reason", None)
            elif route == "baidu":
                from app.service.ocr.recognition_fallback import baidu_region_with_fallback
                material = baidu_region_with_fallback(crop, number, subject, handwriting, collector, ocr_service)
            elif route == "aliyun":
                material = _aliyun_first_read(crop, number, subject, handwriting, collector, ocr_service,
                                              question.pop("_aliyun_block", None), aliyun_fallback)
            elif vision_fallback:
                from app.service.ocr.recognition_fallback import qwen_region
                material = qwen_region(crop, number, subject, handwriting, collector, ocr_service)
            else:
                material = read_region(route, crop, number, subject, handwriting, collector, ocr_service,
                                       block=question.pop("_aliyun_block", None))
            if route == "baidu" and not qwen_placement and _needs_visual_material(material, subject):
                try:
                    from app.service.ocr.recognition_fallback import qwen_region
                    material = qwen_region(crop, number, subject, handwriting, collector, ocr_service)
                except Exception as error:
                    logger.warning("千问原图复核失败，题号=%s error=%s", number, type(error).__name__)
            printed_points = re.match(r"^\s*[(（]\s*(\d{1,2}(?:[.．]\d{1,2})?)\s*分[)）]",
                                      question.get("content", ""))
            if printed_points and material.get("content"):
                recognized_points = re.match(r"^\s*[(（]\s*(\d{1,2}(?:[.．]\d{1,2})?)\s*分[)）]",
                                             material["content"])
                if not recognized_points:
                    material["content"] = printed_points[0] + material["content"]
                elif recognized_points[1].replace("．", ".") != printed_points[1].replace("．", "."):
                    material["review_reason"] = "原卷两次识别的分值不一致，待复核"
            question.update(material)
            if not question.get("review_reason"):
                question.pop("review_reason", None)
            question["type"] = detect_question_type(question["content"], question["options"], question["content"])
            question["recognition_route"] = decide_recognition_route(question).to_dict()
            question["crop_path"] = save_crop(number, crop)
            question["table_expected"] = bool(re.search(r"下表|表中|表内|表格", question["content"]))
            has_figure = bool(re.search(r"如图|下图|图中|示意图|直方图|分布图", question["content"]))
            if has_figure or question["table_expected"] or question.get("figure_description"):
                question.update(has_figure=True, figure_paths=[question["crop_path"]])
            question["use_figure_description"] = bool(question.get("figure_description"))
            if NEXT_PAGE.search(question["content"]):
                question["review_reason"] = "原卷题目跨页，待复核"
            elif (question["table_expected"] or has_figure) and not question.get("figure_description"):
                question["review_reason"] = "区域内图表材料未能完整转写，待复核"
            elif handwriting and question["handwriting_status"] == "unknown":
                question.setdefault("review_reason", "区域内卷面作答未能确认，待复核")
            if handwriting and question["handwriting_text"]:
                question["handwriting_source"] = f"{question.get('recognition_source', route)}:crop"
            if not handwriting:
                question.update(handwriting_text="", handwriting_status=None)
        except Exception as error:
            logger.warning("OCR 链路 %s 区域转写失败，page=%d，question=%s，error=%s",
                           route, page_index + 1, number, type(error).__name__)
            # No unverified text or picture is published as a confirmed question.
            question.update(content="", options=[], crop_path=None, page_region=None,
                            handwriting_text="", review_reason=REVIEW)
        return question

    with ThreadPoolExecutor(max_workers=min(3, len(questions))) as pool:
        transcribed = list(pool.map(transcribe, questions))
    logger.info("原卷整页识别完成 route=%s page=%d 题目数=%d 成功转写=%d 规则数=%d 耗时=%dms",
                route, page_index + 1, len(transcribed),
                sum(bool((q.get("content") or "").strip()) for q in transcribed), len(rules),
                (time.monotonic() - started) * 1000)
    return transcribed, rules


def recognize_card(route, image, ocr_service, collector):
    """按链路识别独立答题卡整页，返回逐行作答文本。

    Args:
        route: 链路名（baidu / aliyun / volcengine / dashscope / qwen_web）。
        image: 答题卡整页图像（numpy 数组）。
        ocr_service: 提供编码方法的服务类。
        collector: Token 用量收集器。

    Returns:
        每行一条 "题号: 作答" 的文本；无作答时返回空字符串。

    Raises:
        ValueError: 视觉接口返回结构无效，或链路名未知。

    副作用：调用一次对应供应商的外部接口（计费）。
    """
    started = time.monotonic()
    logger.info("答题卡整页识别开始 route=%s", route)
    if route == "baidu":
        from app.service.ocr.baidu_ocr import analyze
        result = analyze(ocr_service._encode_crop_to_png_bytes(image), collector, layout=True)
        card_text = spatial_card_text(image, baidu_lines(result, include_handwriting=True))
        logger.info("答题卡整页识别完成 route=%s 行数=%d 耗时=%dms", route,
                    len(card_text.splitlines()), (time.monotonic() - started) * 1000)
        return card_text
    if route == "aliyun":
        raw = _aliyun("RecognizeHandwriting", ocr_service._encode_crop_to_png_bytes(image), collector)
        height, width = image.shape[:2]
        card_text = spatial_card_text(image, aliyun_lines(raw, width, height))
        logger.info("答题卡整页识别完成 route=%s 行数=%d 耗时=%dms", route,
                    len(card_text.splitlines()), (time.monotonic() - started) * 1000)
        return card_text
    if route == "volcengine":
        # Seed 答题卡使用与试卷相同的火山账号，避免路由名虽为 volcengine
        # 却悄悄调用百炼视觉模型。
        from app.service.ocr.volcengine_seed import recognize as seed_recognize
        encoded = ocr_service._encode_crop_to_png_bytes(image)
        data = seed_recognize(encoded, (
            "这是独立答题卡图片。只识别学生明确填写或勾选的答案，忽略姓名、学号、注意事项、"
            "页脚、印刷题干、分值和未标记选项；空白或不确定时不要猜测。"
            '严格只返回 JSON：{"answers":[{"number":"1","answer":"A"}]}。'
        ))
        rows = []
        for item in (data.get("answers") or []) if isinstance(data, dict) else []:
            if not isinstance(item, dict):
                continue
            number = str(item.get("number") or "").strip()
            answer = str(item.get("answer") or "").strip()
            if re.fullmatch(r"[1-9]\d{0,3}", number) and answer:
                rows.append(card_answer_line(number, answer))
        logger.info("答题卡整页识别完成 route=%s 作答行数=%d 耗时=%dms", route, len(rows),
                    (time.monotonic() - started) * 1000)
        return "\n".join(rows)
    if route in ("dashscope", "qwen_web"):
        vision = _web_vision if route == "qwen_web" else _vision
        data = vision(
            ocr_service._encode_crop_to_base64(image),
            '逐栏识别答题卡，每栏从上往下独立读取。忽略注意事项、考生信息、页脚、印刷分值和未标记的选项。'
            '只转写有明确印刷题号与区域对应的真实手写，保留同一题的全部小问。'
            '选择题只读对应题号行内明确标记的选项，不把旁边未编号的字母串依次分配。'
            '不解题，空白、串栏或不确定时省略。'
            '返回 JSON {"answers":[{"number":"10","answer":"BDG"}]}。',
            "vision_answer_card", collector, 2400,
        )
        if not isinstance(data, dict) or not isinstance(data.get("answers"), list):
            raise ValueError("视觉答题卡转写结构无效")
        rows = []
        for item in data["answers"]:
            if not isinstance(item, dict):
                continue
            number, answer = item.get("number"), item.get("answer")
            if not isinstance(number, str) or not re.fullmatch(r"[1-9]\d{0,2}", number):
                continue
            if isinstance(answer, str) and answer.strip():
                rows.append(card_answer_line(number, answer))
        logger.info("答题卡整页识别完成 route=%s 作答行数=%d 耗时=%dms", route, len(rows),
                    (time.monotonic() - started) * 1000)
        return "\n".join(rows)
    raise ValueError("未知 OCR 链路")
