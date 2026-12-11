"""Save OCR-detected figure regions from the original page, independently of the question crop."""
import json
import math
import re

import cv2

_FIGURE_REFERENCES = ("如图", "见图", "下图", "图中", "配图", "示意图", "统计图", "统计表", "图表", "实验装置")


def select_figure(crop, stem):
    """Reject OCR formula/handwriting boxes and isolate a framed panel in a wide region."""
    height, width = crop.shape[:2]
    if width > 2.5 * height:
        gray = cv2.cvtColor(crop, cv2.COLOR_BGR2GRAY)
        ink = cv2.threshold(gray, 160, 255, cv2.THRESH_BINARY_INV)[1]
        contours, _ = cv2.findContours(ink, cv2.RETR_LIST, cv2.CHAIN_APPROX_SIMPLE)
        candidates = []
        for contour in contours:
            x, y, w, h = cv2.boundingRect(contour)
            if not (0.05 * width * height <= w * h <= 0.65 * width * height
                    and h >= 0.35 * height and 0.5 <= w / h <= 2):
                continue
            corners = cv2.approxPolyDP(contour, 0.02 * cv2.arcLength(contour, True), True)
            if len(corners) == 4 and cv2.contourArea(contour) >= 0.88 * w * h:
                candidates.append((w * h, x, y, w, h))
        if candidates:
            _, x, y, w, h = max(candidates)
            return crop[max(y - 3, 0):min(y + h + 3, height),
                        max(x - 3, 0):min(x + w + 3, width)]
    return crop if expected_figure_count(stem) else None



def expected_figure_count(stem):
    numbered = set(re.findall(r"图\s*[（(]\s*(\d+)\s*[）)]", stem))
    return len(numbered) or int(any(ref in stem for ref in _FIGURE_REFERENCES))


def question_figure_regions(image, question, bounds=None):
    """Resolve figure coordinates in the same pixel space as the question crop."""
    height, width = image.shape[:2]
    canvas_width, canvas_height = question.get("figure_canvas") or (width, height)
    if not canvas_width or not canvas_height:
        return
    x_scale, y_scale = width / canvas_width, height / canvas_height
    minimum = max(12, round(min(width, height) * 0.045))
    for box in question.get("figure_boxes") or []:
        try:
            points = [(float(p["x"]) * x_scale, float(p["y"]) * y_scale) for p in box]
            xs, ys = zip(*points)
            x1, x2 = max(0, math.floor(min(xs))), min(width, math.ceil(max(xs)))
            y1, y2 = max(0, math.floor(min(ys))), min(height, math.ceil(max(ys)))
        except (KeyError, TypeError, ValueError, OverflowError):
            continue
        if bounds:
            left, top, right, bottom = bounds
            if not (left <= x1 < x2 <= right and top <= y1 < y2 <= bottom):
                continue
        w, h = x2 - x1, y2 - y1
        if min(w, h) < minimum or max(w, h) > 6 * min(w, h):
            continue
        crop = select_figure(image[y1:y2, x1:x2], question.get("content") or "")
        if crop is not None:
            yield y1, y2, crop


def save_figures(regions, directory, prefix, write_image):
    paths = []
    for _, _, crop in regions:
        path = directory / f"{prefix}_figure_{len(paths) + 1}.png"
        if write_image(path, crop):
            paths.append(str(path))
    return paths


def find_question_table(crop):
    """Find the outer frame of a ruled question table, including its figure cells."""
    height, width = crop.shape[:2]
    gray = cv2.cvtColor(crop, cv2.COLOR_BGR2GRAY)
    ink = cv2.threshold(gray, 180, 255, cv2.THRESH_BINARY_INV)[1]
    horizontal = cv2.morphologyEx(
        ink, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_RECT, (max(12, width // 10), 1))
    )
    vertical = cv2.morphologyEx(
        ink, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_RECT, (1, max(12, height // 10)))
    )
    grid = cv2.dilate(cv2.bitwise_or(horizontal, vertical), None, iterations=2)
    contours, _ = cv2.findContours(grid, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    for x, y, w, h in sorted(map(cv2.boundingRect, contours), key=lambda box: box[2] * box[3], reverse=True):
        if w < width * 0.35 or h < height * 0.15:
            continue
        rows = horizontal[y:y + h, x:x + w].sum(axis=1) > 255 * w * 0.35
        cols = vertical[y:y + h, x:x + w].sum(axis=0) > 255 * h * 0.35
        row_lines = sum(rows[1:] & ~rows[:-1]) + int(rows[0])
        col_lines = sum(cols[1:] & ~cols[:-1]) + int(cols[0])
        if row_lines >= 3 and col_lines >= 3:
            return crop[max(0, y - 3):y + h + 3, max(0, x - 3):x + w + 3]
    return None


def read_question_table(client, image, include_answer, token_collector=None, subject=None):
    from app.core.logger import logger
    from app.service.ocr.subject_rules import subject_rule
    from .settings import AliyunSettings
    from .vision_api import parse_json_response

    prompt = (
        '逐字转写这道试卷题。按表格从上到下、每行从左到右读取，用普通文本换行，不用 Markdown 表格或竖线。保留行标题、所有印刷条件、'
        '每项任务、图号、参考数据。题干不得混入手写，填写处用____。'
        '另外客观描述每幅图中确实可见的点、位置关系、标注和数值。'
        '手写作答单独转写，保留表内填空和表外推导，不订正、不代做。'
        '任何关键条件、图或手写内容无法确认时，complete 填 false，不要猜测。'
        '仅返回 JSON，字段 stem（字符串，完整印刷题干，按行分段）、figures（按图号组织的描述对象）、'
        'student_answer（手写，空白返回空字符串）、complete（布尔值）。'
    )
    prompt += "\n" + subject_rule(subject, "recognition")
    if not include_answer:
        prompt += '本次作答来自独立答题卡，忽略切片中笔迹，student_answer 返回空字符串。'
    response = parse_json_response(client.analyze_paper(
        image, prompt, token_collector=token_collector, stage="vision_question_table",
        max_tokens=AliyunSettings.VISION_MAX_TOKENS_LONG,
    ))
    if not isinstance(response, dict) or response.get("complete") is not True:
        logger.warning("表格题识别待复核 | 阶段=vision_question_table | 原因=模型未确认材料及作答完整")
        return None

    stem = response.get("stem")
    answer = response.get("student_answer")
    figures = response.get("figures")
    if isinstance(figures, (dict, list)):
        figures = json.dumps(figures, ensure_ascii=False) if figures else ""
    if not isinstance(stem, str) or not stem.strip() or not isinstance(answer, str) or not isinstance(figures, str):
        logger.warning("表格题识别待复核 | 阶段=vision_question_table | 原因=题干、配图或作答字段格式无效")
        return None
    stem = re.sub(r"(?m)^\s*\|(?:[ :|-]+)\|\s*$", "", stem)
    stem = re.sub(r"(?m)^ *\| *([^|\n]+?) *\| *", r"\1：", stem)
    stem = re.sub(r"(?m) *\| *$", "", stem)
    return {"stem": stem.strip(), "figures": figures.strip(), "student_answer": answer.strip()}
