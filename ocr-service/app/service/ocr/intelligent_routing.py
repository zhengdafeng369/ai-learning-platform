"""题目级识别分级、结果校验和路由决策。

该模块只负责本地、确定性的决策，不直接调用云服务。调用方可以把
``route`` 返回的通道交给现有 OCR 适配器，并使用 ``validate_result``
决定是否升级或进入人工复核。
"""

from __future__ import annotations

import re
from dataclasses import dataclass, asdict
from typing import Any, Dict, Iterable, Optional


GRAPHIC_TERMS = (
    "结构式", "苯环", "键线式", "几何", "坐标系", "函数图", "电路",
    "实验装置", "示意图", "如图", "下图", "直方图", "表格", "证明",
)
QUESTION_NUMBER = re.compile(r"^\s*(\d{1,3})\s*[.．、)）]")


@dataclass(frozen=True)
class RouteDecision:
    """题目路由结果，便于写入诊断字段或日志。"""

    channel: str
    difficulty: str
    score: float
    reasons: tuple[str, ...]

    def to_dict(self) -> Dict[str, Any]:
        return asdict(self)


def _text(question: Dict[str, Any]) -> str:
    return " ".join(str(question.get(key) or "") for key in ("content", "text", "stem"))


def _has_graphic_signal(text: str, question: Dict[str, Any]) -> bool:
    if any(term in text for term in GRAPHIC_TERMS):
        return True
    return bool(question.get("figure") or question.get("image") or question.get("has_figure"))


def _confidence(question: Dict[str, Any]) -> Optional[float]:
    value = question.get("ocr_confidence", question.get("confidence"))
    try:
        value = float(value)
    except (TypeError, ValueError):
        return None
    return value / 100 if value > 1 else value


def route(question: Dict[str, Any]) -> RouteDecision:
    """按图形、题型、OCR 置信度和文本完整性选择识别通道。

    ``local``、``lightweight``、``vision`` 分别对应本地、轻量多模态和复杂视觉
    通道。规则优先保证复杂题升级，避免过度预处理或低置信结果直接判分。
    """
    text = _text(question)
    confidence = _confidence(question)
    reasons = []
    score = 0.0
    if _has_graphic_signal(text, question):
        score += 0.65
        reasons.append("graphic_or_formula")
    if confidence is not None and confidence < 0.70:
        score += 0.45
        reasons.append("low_ocr_confidence")
    elif confidence is not None and confidence < 0.90:
        score += 0.20
        reasons.append("medium_ocr_confidence")
    if question.get("handwritten") or question.get("handwriting_text"):
        score += 0.20
        reasons.append("handwriting")
    if question.get("choice_mark") or question.get("mark_type"):
        reasons.append("choice_mark")
    if not text.strip() or not QUESTION_NUMBER.search(text):
        score += 0.25
        reasons.append("incomplete_text")

    if score >= 0.65:
        channel, difficulty = "vision", "hard"
    elif score >= 0.20:
        channel, difficulty = "lightweight", "medium"
    else:
        channel, difficulty = "local", "easy"
    return RouteDecision(channel, difficulty, min(score, 1.0), tuple(reasons))


def classify_difficulty(question: Dict[str, Any], second_result: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """执行 V2.0 四维难度分级，返回可追溯的分数和原因。"""
    text = _text(question)
    reasons = []
    score = 0
    if _has_graphic_signal(text, question):
        score += 3
        reasons.append("版式含图形或公式")
    confidence = _confidence(question)
    if confidence is not None:
        if confidence < .70:
            score += 3
            reasons.append("OCR置信度低于70%")
        elif confidence < .90:
            score += 1
            reasons.append("OCR置信度处于70%-90%")
    if question.get("validation_failed") or question.get("formula_invalid"):
        score += 2
        reasons.append("结果合理性校验失败")
    if second_result is not None:
        first = str(question.get("text") or question.get("content") or "")
        second = str(second_result.get("text") or second_result.get("content") or "")
        if first and second and first != second:
            score += 2
            reasons.append("两次识别结果不一致")
    level = "hard" if score >= 3 else "medium" if score >= 1 else "easy"
    return {"level": level, "score": score, "reasons": reasons}


def validate_result(question: Dict[str, Any], result: Dict[str, Any]) -> Dict[str, Any]:
    """校验识别结果并给出是否升级或人工复核的确定性结论。"""
    issues = []
    if not isinstance(result, dict):
        issues.append("result_not_object")
        result = {}
    if not str(result.get("text") or result.get("content") or "").strip():
        issues.append("empty_text")
    confidence = _confidence(result)
    if confidence is not None and confidence < 0.80:
        issues.append("low_result_confidence")
    if question.get("type") in ("选择题", "单选题", "多选题") and not (
        result.get("answer") or result.get("selected_options") or result.get("choice_mark")
    ):
        issues.append("choice_answer_missing")
    decision = route({**question, **result})
    return {
        "valid": not issues,
        "needs_upgrade": bool(issues) and decision.channel != "vision",
        "needs_review": bool(issues) and decision.channel == "vision",
        "issues": issues,
        "route": decision.to_dict(),
    }


def route_questions(questions: Iterable[Dict[str, Any]]) -> list[Dict[str, Any]]:
    """为一批题目附加路由诊断，不修改原题目对象。"""
    return [{**question, "recognition_route": route(question).to_dict()} for question in questions]
