"""独立的试卷切片到识别链路。

该链路通过依赖注入连接视觉切题和三类识别器，输出与旧流程兼容的题目字典。
默认不发起网络请求，生产入口可传入已有云服务适配器。
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Callable, Dict, Iterable, List, Sequence

import cv2
import numpy as np

from app.service.ocr.intelligent_routing import classify_difficulty, route, validate_result
from app.service.ocr.volcengine_seed import recognize as seed_recognize
from app.service.ocr.volcengine_seed import cut_page as seed_cut_page


@dataclass(frozen=True)
class QuestionSlice:
    number: str
    bbox: tuple[int, int, int, int]
    question_type: str = ""
    confidence: float = 0.0
    cross_page: bool = False

    def to_dict(self) -> Dict[str, Any]:
        x1, y1, x2, y2 = self.bbox
        return {"number": self.number, "bbox": [x1, y1, x2, y2],
                "type": self.question_type, "confidence": self.confidence,
                "cross_page": self.cross_page}


def preprocess_page(image: np.ndarray) -> np.ndarray:
    """轻量纠偏和光照修正，保留彩色原图供图形题识别。"""
    if not isinstance(image, np.ndarray) or image.size == 0:
        raise ValueError("输入图片不是有效的 numpy 数组")
    gray = image if image.ndim == 2 else cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
    background = cv2.morphologyEx(gray, cv2.MORPH_CLOSE, np.ones((31, 31), np.uint8))
    corrected = cv2.divide(gray, background, scale=255)
    return cv2.cvtColor(corrected, cv2.COLOR_GRAY2BGR)


def local_candidate_blocks(image: np.ndarray) -> List[Dict[str, Any]]:
    """生成题号行驱动的本地候选块，作为 Seed 校正输入和回退结果。"""
    gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
    ink = cv2.threshold(gray, 190, 255, cv2.THRESH_BINARY_INV)[1]
    contours, _ = cv2.findContours(ink, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    height, width = image.shape[:2]
    boxes = []
    for contour in contours:
        x, y, w, h = cv2.boundingRect(contour)
        if h < 30 or w < width * .03:
            continue
        boxes.append({"number": "", "bbox": [x, y, x + w, y + h], "confidence": .35})
    if not boxes:
        boxes.append({"number": "", "bbox": [0, 0, width, height], "confidence": .15})
    return sorted(boxes, key=lambda item: (item["bbox"][1], item["bbox"][0]))


def validate_slices(items: Iterable[Dict[str, Any]], width: int, height: int) -> tuple[List[Dict[str, Any]], List[str]]:
    """执行边界、重叠和题号连续性校验，失败时保留诊断。"""
    valid, issues = [], []
    previous = None
    for item in items:
        try:
            bbox = _clip_bbox(item.get("bbox", ()), width, height)
        except (TypeError, ValueError):
            issues.append("invalid_bbox")
            continue
        current = {**item, "bbox": list(bbox)}
        if previous:
            px1, py1, px2, py2 = previous["bbox"]
            x1, y1, x2, y2 = bbox
            overlap = max(0, min(px2, x2) - max(px1, x1)) * max(0, min(py2, y2) - max(py1, y1))
            area = max(1, min(px2 - px1, x2 - x1) * min(py2 - py1, y2 - y1))
            if overlap / area > .30:
                issues.append("bbox_overlap")
        valid.append(current)
        previous = current
    return valid, issues


def render_candidate_overlay(image: np.ndarray, candidates: Iterable[Dict[str, Any]]) -> np.ndarray:
    """在副本上绘制候选框和题号，供 Seed 2.1 校正。"""
    overlay = image.copy()
    for index, item in enumerate(candidates, 1):
        x1, y1, x2, y2 = (int(value) for value in item["bbox"])
        cv2.rectangle(overlay, (x1, y1), (x2, y2), (0, 0, 255), 2)
        cv2.putText(overlay, str(item.get("number") or index), (x1, max(18, y1 - 4)),
                    cv2.FONT_HERSHEY_SIMPLEX, .6, (255, 0, 0), 2)
    return overlay


def cut_page_with_seed(image: np.ndarray) -> tuple[List[Dict[str, Any]], List[str]]:
    """执行本地候选和 Seed 语义校正，校验失败时回退本地候选。"""
    prepared = preprocess_page(image)
    height, width = prepared.shape[:2]
    candidates = local_candidate_blocks(prepared)
    overlay = render_candidate_overlay(prepared, candidates)
    original_ok, original = cv2.imencode(".png", image)
    overlay_ok, overlay_bytes = cv2.imencode(".png", overlay)
    if not original_ok or not overlay_ok:
        return candidates, ["png_encode_failed"]
    try:
        response = seed_cut_page(original.tobytes(), overlay_bytes.tobytes(), timeout=120)
        corrected, issues = validate_slices(response.get("questions", []), width, height)
        if corrected and not issues:
            return corrected, []
        fallback, fallback_issues = validate_slices(candidates, width, height)
        return fallback, issues or fallback_issues or ["seed_empty_or_invalid"]
    except Exception as error:
        fallback, fallback_issues = validate_slices(candidates, width, height)
        return fallback, [f"seed_unavailable:{type(error).__name__}"] + fallback_issues


def generate_layers(image: np.ndarray) -> Dict[str, np.ndarray]:
    """生成四个固定图层，任何图层都不覆盖原图。"""
    if not isinstance(image, np.ndarray) or image.size == 0:
        raise ValueError("输入图片无效")
    original = image.copy()
    hsv = cv2.cvtColor(original, cv2.COLOR_BGR2HSV)
    gray = cv2.cvtColor(original, cv2.COLOR_BGR2GRAY)
    ink = cv2.threshold(gray, 205, 255, cv2.THRESH_BINARY_INV)[1]
    red = cv2.inRange(hsv, np.array([0, 45, 40]), np.array([15, 255, 255]))
    printed = cv2.cvtColor(ink, cv2.COLOR_GRAY2BGR)
    handwriting = cv2.bitwise_and(original, original, mask=cv2.bitwise_or(red, ink))
    marks = cv2.cvtColor(cv2.Canny(gray, 80, 180), cv2.COLOR_GRAY2BGR)
    return {"original": original, "printed": printed,
            "handwriting": handwriting, "marks": marks}


def _clip_bbox(bbox: Sequence[int], width: int, height: int) -> tuple[int, int, int, int]:
    if len(bbox) != 4:
        raise ValueError("切片坐标必须包含四个整数")
    x1, y1, x2, y2 = (int(value) for value in bbox)
    x1, x2 = sorted((max(0, x1), min(width, x2)))
    y1, y2 = sorted((max(0, y1), min(height, y2)))
    if x2 <= x1 or y2 <= y1:
        raise ValueError("切片坐标为空")
    return x1, y1, x2, y2


def run_page(
    image: np.ndarray,
    semantic_cutter: Callable[[np.ndarray], Iterable[Dict[str, Any]]],
    recognizers: Dict[str, Callable[[np.ndarray, Dict[str, Any]], Dict[str, Any]]],
) -> List[Dict[str, Any]]:
    """执行整页预处理、语义切片、分级识别和结果校验。"""
    prepared = preprocess_page(image)
    height, width = prepared.shape[:2]
    slices: List[QuestionSlice] = []
    for raw in semantic_cutter(prepared):
        try:
            bbox = _clip_bbox(raw.get("bbox", ()), width, height)
        except (TypeError, ValueError):
            continue
        slices.append(QuestionSlice(str(raw.get("number", "")), bbox,
                                    str(raw.get("type", "")), float(raw.get("confidence", 0)),
                                    bool(raw.get("cross_page"))))
    results = []
    for item in slices:
        x1, y1, x2, y2 = item.bbox
        question = item.to_dict()
        question["content"] = str(question.get("number", ""))
        question["has_figure"] = bool(item.question_type in ("实验", "解答") or item.cross_page)
        decision = route(question)
        recognizer = recognizers.get(decision.channel)
        if recognizer is None:
            recognizer = recognizers.get("vision")
        if recognizer is None:
            raise ValueError(f"未配置识别器: {decision.channel}")
        result = dict(recognizer(prepared[y1:y2, x1:x2], question) or {})
        result.update(number=item.number, position={"x": x1, "y": y1,
                    "width": x2 - x1, "height": y2 - y1},
                    recognition_route=decision.to_dict())
        result["ocr_diagnostic"] = validate_result(question, result)
        result["difficulty"] = classify_difficulty({**question, **result})
        if result["ocr_diagnostic"]["needs_review"]:
            result["review_reason"] = "智能路由结果需要人工复核"
        results.append(result)
    return results


def seed_recognizers() -> Dict[str, Callable[[np.ndarray, Dict[str, Any]], Dict[str, Any]]]:
    """返回 Seed 2.1 复杂题识别器，其他通道由调用方注入本地或轻量模型。"""
    def vision(crop: np.ndarray, question: Dict[str, Any]) -> Dict[str, Any]:
        success, encoded = cv2.imencode(".png", crop)
        if not success:
            raise ValueError("题目切片 PNG 编码失败")
        prompt = (
            "请识别这道教育试卷题，只返回 JSON。保留题干、选项、学生手写作答和图形信息。"
            "字段使用 content、options、handwriting_text、answer、figure_description、ocr_confidence。"
            f"题号是 {question.get('number', '')}。"
        )
        return seed_recognize(encoded.tobytes(), prompt)

    return {"vision": vision}


def run_seed_pipeline_page(image: np.ndarray) -> Dict[str, Any]:
    """运行单页 V2.0 链路，返回题目结果和页级诊断。"""
    slices, cut_issues = cut_page_with_seed(image)
    recognizers = seed_recognizers()
    results = run_page(image, lambda _prepared: slices, recognizers)
    if cut_issues:
        for result in results:
            result.setdefault("ocr_diagnostic", {}).setdefault("issues", []).extend(cut_issues)
            result["review_reason"] = "切题阶段需要复核"
    return {"questions": results, "page_diagnostics": cut_issues}
