"""题号与题型匹配的纯函数集合。

题号负责卷内定位，题型负责判分规则与参考源兼容；两者都通过后再由题干/选项内容兜底。
这里只做可单测的规范化与判定，不访问数据库、不调用模型。
"""
from __future__ import annotations

import re
import unicodedata
from collections import Counter, defaultdict
from typing import Any, Dict, Iterable, List, Optional, Tuple

from app.service.ocr.choice_answers import CHOICE_TYPES, normalize_question_type

# 题号：支持 14 / 14-1 / 14(1) / 14（1）/ 14-1-1
_NUMBER_KEY = re.compile(r"^\s*(\d{1,4})(?:\s*[-－—]\s*(\d{1,2})(?:\s*[-－—]\s*(\d{1,2}))?)?\s*$")
_NUMBER_WITH_SUB = re.compile(r"^\s*(\d{1,4})\s*[（(]\s*(\d{1,2})\s*[)）]\s*$")
_SUB_LINE = re.compile(r"(?m)^\s*[（(]\s*(\d{1,2})\s*[)）]")
_SUB_INLINE = re.compile(r"[（(]\s*(\d{1,2})\s*[)）]")
_CHOICE_FAMILY = {"选择题", "单选题", "多选题"}
_SUBJECTIVE_FAMILY = {"解答题", "计算题", "作文题", "阅读题"}
_OBJECTIVE_FAMILY = _CHOICE_FAMILY | {"判断题", "填空题"}

_JUDGE_VALUES = {
    "正确", "对", "√", "TRUE", "T", "是", "YES",
    "错误", "错", "×", "X", "FALSE", "F", "否", "NO",
}

# 待核原因码 → 面向前端/老师的中文说明；原因码本身保留在 matching.decision 中。
REVIEW_REASON_TEXT = {
    "type_conflict": "识别题型与参考答案题型不一致，待复核",
    "option_mismatch": "识别选项与参考答案选项内容不一致，待复核",
    "number_shift_suspected": "题干与参考答案一致但题号不一致，疑似题号偏移，待复核",
    "number_source_untrusted": "题号来源为推断或已调整，请核对题号",
    "invalid_choice_response": "选择题作答标记无法确认，待复核",
    "invalid_judge_response": "判断题作答标记无法确认，待复核",
    "type_unknown": "题型无法可靠确认，待复核",
    "needs_review": "匹配结果需人工复核",
    "reference_mismatch": "识别题干与发布试卷未可靠匹配，请核对上传页和题号",
}

MODEL_TYPE_CONFIDENCE_THRESHOLD = 0.8


def review_reason_text(code: Any, default: str = "匹配结果需人工复核") -> str:
    """把待核原因码转换为中文提示，未知原因码返回默认文案。"""
    return REVIEW_REASON_TEXT.get(str(code or ""), default)


def normalize_number(value: Any) -> Dict[str, Any]:
    """把题号解析为 {main, sub, blank, key}；无法解析时 key 保留原文本。"""
    raw = "" if value is None else str(value).strip()
    # 去掉末尾分隔符；带小问括号的 14（1） 不能把右括号一起剥掉
    raw = (re.sub(r"[.．、]+$", "", raw) if re.search(r"[（(]", raw)
           else re.sub(r"[.．、)）]+$", "", raw)).strip()
    if not raw:
        return {"main": None, "sub": None, "blank": None, "key": ""}
    for pattern in (_NUMBER_KEY, _NUMBER_WITH_SUB):
        matched = pattern.match(raw)
        if matched:
            main = int(matched.group(1))
            sub = int(matched.group(2)) if matched.group(2) else None
            blank = int(matched.group(3)) if matched.lastindex and matched.lastindex >= 3 and matched.group(3) else None
            key = str(main)
            if sub is not None:
                key += f"-{sub}"
                if blank is not None:
                    key += f"-{blank}"
            return {"main": main, "sub": sub, "blank": blank, "key": key}
    # 已经是规范键或非数字题号，原样保留
    return {"main": None, "sub": None, "blank": None, "key": raw}


def number_key_for(question: Dict[str, Any]) -> str:
    """读取题目规范题号；兼容 page_qualified_number 与旧字段。"""
    if question.get("number_key"):
        return str(question["number_key"]).strip()
    raw = question.get("original_number") or question.get("raw_no") or question.get("number")
    return normalize_number(raw)["key"]


def question_key_for(question: Dict[str, Any]) -> str:
    """整卷唯一的题目身份；普通题兼容旧 number_key，分层题带 scope_key。"""
    existing = str(question.get("question_key") or "").strip()
    if existing:
        return existing
    legacy = number_key_for(question)
    scope = str(question.get("scope_key") or "").strip()
    if not scope:
        return legacy
    main = question.get("number_main")
    if main is None:
        return f"{scope}-{legacy}" if legacy else scope
    key = f"{scope}-q{main}"
    sub = question.get("sub_number")
    if sub is not None:
        key += f"-{sub}"
    return key


def parse_sub_numbers(content: str) -> List[int]:
    """从题干中提取小问编号；优先行首 (1)(2)，否则取行内编号。"""
    text = str(content or "")
    matches = _SUB_LINE.findall(text) or _SUB_INLINE.findall(text)
    numbers = sorted({int(value) for value in matches if 1 <= int(value) <= 20})
    return numbers


def extract_subquestion_nodes(number_key: str, content: str) -> List[Dict[str, Any]]:
    """Build matchable child keys (14-1, 14-2) without splitting the main question record.

    The image and document paths share this representation.  A child node is
    derived only from a stem; its text is the content following its ``(n)``
    marker.  The main question remains the unit persisted in t_question.
    """
    text = str(content or "")
    if not text:
        return []
    matches = list(_SUB_LINE.finditer(text))
    if not matches:
        # Avoid treating f(1), g(2) or a parenthesized number in a formula as a
        # subquestion list; only use inline markers after a non-operand boundary.
        inline_re = re.compile(r"(?<![A-Za-z0-9_）)])[（(]\s*(\d{1,2})\s*[)）]")
        inline = list(inline_re.finditer(text))
        matches = inline if len(inline) >= 2 else []
    if not matches:
        return []
    nodes: List[Dict[str, Any]] = []
    base = str(number_key or "").strip()
    for index, match in enumerate(matches):
        child_no = int(match.group(1))
        if not 1 <= child_no <= 20:
            continue
        end = matches[index + 1].start() if index + 1 < len(matches) else len(text)
        child_key = f"{base}-{child_no}" if base else str(child_no)
        nodes.append({
            "number": child_no,
            "number_key": child_key,
            "content": text[match.end():end].strip(),
        })
    return nodes


def apply_question_structure(question: Dict[str, Any], *, content: Optional[str] = None,
                             type_source: Optional[str] = None) -> Dict[str, Any]:
    """Fill the shared number/type/subquestion structure for either source.

    Image cut and Word/PDF document parsers both call this so matching always
    works on ``number_key`` and canonical ``type`` rather than source-specific
    strings.  It is pure and preserves the legacy integer ``number`` field.
    """
    text = content if content is not None else (question.get("content") or question.get("stem") or "")
    ensure_number_fields(question)
    question["question_key"] = question_key_for(question)
    question["type"] = normalize_question_type(question.get("type"))
    if type_source and not question.get("type_source"):
        question["type_source"] = type_source
    # 参考补全或续题合并可能改变 stem，统一在每次结构收口时重新计算子题键。
    question["sub_questions"] = extract_subquestion_nodes(question.get("question_key"), text)
    matching = question.setdefault("matching", {})
    matching["number"] = {
        "key": question.get("number_key"),
        "question_key": question.get("question_key"),
        "scope_key": question.get("scope_key"),
        "scope_path": question.get("scope_path"),
        "main": question.get("number_main"),
        "sub": question.get("sub_number"),
        "source": question.get("number_source"),
        "trusted": number_trusted(question),
    }
    matching.setdefault("type", {})["value"] = question["type"]
    if question.get("type_source"):
        matching["type"].setdefault("source", question.get("type_source"))
    return question


def number_trusted(question: Dict[str, Any]) -> bool:
    """只有卷面印刷/可靠补回的题号才参与严格对齐。"""
    if question.get("number_adjusted") or question.get("page_qualified_number"):
        return False
    source = question.get("number_source") or "printed"
    return source in ("printed", "recovered")


def ensure_number_fields(question: Dict[str, Any]) -> Dict[str, Any]:
    """补全题号规范字段，不改动原有 number 整数字段。"""
    parsed = normalize_number(
        question.get("original_number") or question.get("raw_no") or question.get("number")
    )
    question["number_main"] = parsed["main"]
    question["sub_number"] = parsed["sub"]
    question["number_key"] = number_key_for(question)
    if not question.get("number_source"):
        if question.get("number_adjusted"):
            question["number_source"] = "adjusted"
        elif parsed["main"] is not None:
            question["number_source"] = "printed"
        else:
            question["number_source"] = "inferred"
    return question


def check_number_format(questions: Iterable[Dict[str, Any]]) -> Dict[str, Any]:
    """卷内题号校验：连续性、唯一性、小问完整性。

    页面切题返回的题号是页内题号，因此按 page_index 分域校验；没有页码时按全卷校验。
    """
    questions = list(questions)
    missing_numbers: List[int] = []
    duplicate_keys: List[str] = []
    incomplete_keys: List[str] = []
    page_conflicts: List[str] = []

    by_scope: Dict[Any, List[int]] = defaultdict(list)
    seen: Counter = Counter()
    for question in questions:
        ensure_number_fields(question)
        key = question["number_key"]
        scope = question.get("scope_key") or question.get("page_index")
        if key:
            seen[(scope, key)] += 1
        main = question.get("number_main")
        if main is None:
            continue
        by_scope[scope].append(main)
        text = question.get("content") or question.get("stem") or ""
        sub_numbers = parse_sub_numbers(text)
        if not sub_numbers and question.get("sub_questions"):
            sub_numbers = sorted({int(node.get("number")) for node in question["sub_questions"]
                                  if isinstance(node, dict) and str(node.get("number") or "").isdigit()})
        if sub_numbers:
            question["sub_numbers"] = sub_numbers
            if sub_numbers[0] != 1 or sub_numbers != list(range(1, sub_numbers[-1] + 1)):
                incomplete_keys.append(key)
        if question.get("incomplete_subquestions"):
            incomplete_keys.append(key)

    for scope, mains in by_scope.items():
        if not mains:
            continue
        start = 1 if scope is None else min(mains)
        missing = [number for number in range(start, max(mains) + 1) if number not in mains]
        missing_numbers.extend(missing)

    for (scope, key), count in seen.items():
        if count > 1:
            duplicate_keys.append(key)
            page_conflicts.append(f"{scope if scope is not None else 'global'}:{key}")

    if duplicate_keys:
        outcome = "duplicate"
    elif incomplete_keys:
        outcome = "sub_incomplete"
    elif missing_numbers:
        outcome = "missing"
    else:
        outcome = "ok"
    result = {
        "outcome": outcome,
        "missing_numbers": sorted(set(missing_numbers)),
        "duplicate_keys": sorted(set(duplicate_keys)),
        "incomplete_keys": sorted(set(incomplete_keys)),
        "page_conflicts": page_conflicts,
    }
    for question in questions:
        question["number_check"] = dict(result)
    return result


def type_family(value: Any) -> str:
    """题型大类：choice / objective / subjective / unknown。"""
    question_type = normalize_question_type(value)
    if question_type in _CHOICE_FAMILY:
        return "choice"
    if question_type in _OBJECTIVE_FAMILY:
        return "objective"
    if question_type in _SUBJECTIVE_FAMILY:
        return "subjective"
    return "unknown"


def type_compatible(recognized: Any, reference: Any) -> Tuple[str, str]:
    """判定识别题型与参考题型的兼容关系，返回 (outcome, 采用题型)。"""
    actual = normalize_question_type(recognized)
    expected = normalize_question_type(reference)
    if actual == "未知" and expected == "未知":
        return "type_unknown", "未知"
    if actual == "未知":
        return "type_from_reference", expected
    if expected == "未知":
        return "type_to_reference", actual
    if actual == expected:
        return "type_exact", actual
    if actual in _CHOICE_FAMILY and expected in _CHOICE_FAMILY:
        return "type_compatible", expected
    if actual in _SUBJECTIVE_FAMILY and expected in _SUBJECTIVE_FAMILY:
        return "type_compatible", expected
    return "type_conflict", actual


def infer_question_type(question: Dict[str, Any]) -> Tuple[str, str]:
    """规则推断题型；返回 (规范题型, 来源)。不覆盖已有可信题型。"""
    current = normalize_question_type(question.get("type"))
    if current != "未知":
        return current, "existing"
    try:
        from app.service.ocr.question_text import detect_question_type
    except Exception:  # pragma: no cover - 仅防御可选依赖
        detect_question_type = None
    detected = "未知"
    if detect_question_type is not None:
        detected = normalize_question_type(
            detect_question_type(
                str(question.get("content") or ""),
                list(question.get("options") or []),
                str(question.get("content") or ""),
            )
        )
    if detected != "未知":
        return detected, "rule"
    # 只有结构化选项、没有题干时的兜底
    options = question.get("options") or []
    if len(options) >= 2:
        return "选择题", "rule"
    return "未知", "unknown"


def ask_model_type(question: Dict[str, Any], classifier=None, subject: Optional[str] = None):
    """调用模型判断题型；返回 (规范题型, 置信度, 理由) 或 None（不可用/失败）。"""
    if classifier is None:
        try:
            from app.service.ocr.deepseek_correction_service import DeepSeekCorrectionService
            service = DeepSeekCorrectionService()
            if not service.available:
                return None
            classifier = lambda item: service.classify_question_type(item, subject)
        except Exception:  # pragma: no cover - 依赖不可用时不影响规则链路
            return None
    try:
        raw = classifier(question)
    except Exception:
        return None
    if not isinstance(raw, dict):
        return None
    kind = normalize_question_type(raw.get("type"))
    try:
        confidence = max(0.0, min(1.0, float(raw.get("confidence") or 0)))
    except (TypeError, ValueError):
        confidence = 0.0
    return kind, confidence, str(raw.get("reason") or "")


def validate_answer_shape(question_type: Any, answer: Any) -> Tuple[str, Optional[str]]:
    """校验作答是否符合题型合法形态；返回 (归一后的作答, 失败原因或 None)。"""
    text = "" if answer is None else str(answer).strip()
    if not text:
        return "", None
    kind = normalize_question_type(question_type)
    if kind in _CHOICE_FAMILY:
        compact = re.sub(r"[\s,，、;；]+", "", text.upper())
        if (not re.fullmatch(r"[A-H]{1,8}", compact) or len(set(compact)) != len(compact)
                or (kind == "单选题" and len(compact) != 1)):
            return "", "invalid_choice_response"
        return compact, None
    if kind == "判断题":
        normalized = unicodedata.normalize("NFKC", text).strip().upper()
        if normalized not in _JUDGE_VALUES:
            return text, "invalid_judge_response"
        return text, None
    # 填空/主观/未知题型不在形态层拒绝，交给后续比对或模型
    return text, None


def grading_route(question_type: Any) -> str:
    """题型对应的默认判分路由。"""
    kind = normalize_question_type(question_type)
    if kind in _OBJECTIVE_FAMILY:
        return "local"
    if kind in _SUBJECTIVE_FAMILY:
        return "model_compare"
    return "model_full"


def decide_match(
    *,
    number_match: bool,
    type_outcome: str,
    content_match: Optional[bool] = None,
    option_match: Optional[bool] = None,
    number_trusted_flag: bool = True,
) -> Dict[str, Any]:
    """按「题号 × 题型 × 内容」矩阵输出统一决策。"""
    if type_outcome == "type_conflict":
        if number_match and content_match and option_match is not False:
            return {"outcome": "matched_type_overridden", "review_reason": None,
                    "grading_route": "auto"}
        if number_match:
            return {"outcome": "needs_review", "review_reason": "type_conflict",
                    "grading_route": "review"}
        return {"outcome": "unmatched", "review_reason": "type_conflict", "grading_route": "model_full"}

    if number_match:
        if option_match is False:
            return {"outcome": "needs_review", "review_reason": "option_mismatch",
                    "grading_route": "review"}
        if not number_trusted_flag:
            return {"outcome": "matched_number_inferred", "review_reason": "number_source_untrusted",
                    "grading_route": "auto"}
        return {"outcome": "matched", "review_reason": None, "grading_route": "auto"}

    if content_match and option_match is not False:
        # 题号对不上但内容高度一致：只给候选，不自动改题号
        return {"outcome": "needs_review", "review_reason": "number_shift_suspected",
                "grading_route": "review"}
    return {"outcome": "unmatched", "review_reason": None, "grading_route": "model_full"}


def apply_decision(question: Dict[str, Any], decision: Dict[str, Any]) -> None:
    """把匹配决策合并进题目诊断字段，保持旧字段可用。"""
    question["match_outcome"] = decision.get("outcome")
    reason = decision.get("review_reason")
    if reason:
        question.setdefault("review_reason_code", reason)
        question.setdefault("review_reason", review_reason_text(reason))
    matching = question.setdefault("matching", {})
    matching["decision"] = dict(decision)


def finalize_question_matching(questions: Iterable[Dict[str, Any]], *, allow_model_fallback: bool = False,
                               model_classifier=None, subject: Optional[str] = None) -> None:
    """题型兜底推断 + 作答形态复核，并补齐统一的 matching 结构。

    allow_model_fallback 为 True 时，规则无法确认的题型会调用模型兜底；
    高置信度采用并标记来源 model，低置信度或无法判断仍进入人工待核。
    """
    for question in questions:
        apply_question_structure(question)
        current = normalize_question_type(question.get("type"))
        inferred, source = infer_question_type(question)
        model_confidence = None
        model_reason = ""
        if current == "未知" and inferred != "未知":
            question["type"] = inferred
            question["type_source"] = "rule"
        elif current == "未知":
            if allow_model_fallback:
                guess = ask_model_type(question, model_classifier, subject)
                if guess:
                    kind, confidence, model_reason = guess
                    model_confidence = confidence
                    if kind != "未知" and confidence >= MODEL_TYPE_CONFIDENCE_THRESHOLD:
                        question["type"] = kind
                        question["type_source"] = "model"
                    else:
                        question["type_source"] = "unknown"
                        question.setdefault("review_reason_code", "type_unknown")
                        question.setdefault("review_reason", review_reason_text("type_unknown"))
                        question.setdefault("match_outcome", "needs_review")
                        matching = question.setdefault("matching", {})
                        matching.setdefault("decision", {
                            "outcome": "needs_review", "review_reason": "type_unknown", "grading_route": "review",
                        })
                else:
                    question["type_source"] = "unknown"
            else:
                question["type_source"] = "unknown"
        elif not question.get("type_source"):
            question["type_source"] = "ocr_api"
        answer = question.get("student_answer") or question.get("handwriting_text") or ""
        normalized_answer, shape_error = validate_answer_shape(question.get("type"), answer)
        if shape_error:
            question["student_answer"] = question["handwriting_text"] = ""
            question["answer_unconfirmed"] = True
            question["ocr_diagnostic"] = "答题卡作答形态与题型不一致，无法确认"
            matching = question.setdefault("matching", {})
            matching["decision"] = {
                "outcome": "needs_review", "review_reason": shape_error, "grading_route": "review",
            }
            question["match_outcome"] = "needs_review"
            question.setdefault("review_reason_code", shape_error)
            question.setdefault("review_reason", review_reason_text(shape_error))
        elif normalized_answer and normalize_question_type(question.get("type")) in _CHOICE_FAMILY:
            question["student_answer"] = normalized_answer
            question["handwriting_text"] = normalized_answer
        matching = question.setdefault("matching", {})
        type_info = matching.setdefault("type", {})
        type_info["value"] = normalize_question_type(question.get("type"))
        type_info.setdefault("source", question.get("type_source"))
        if model_confidence is not None:
            type_info["model_confidence"] = round(model_confidence, 3)
            if model_reason:
                type_info["model_reason"] = model_reason
        decision = matching.setdefault("decision", {})
        if decision.get("grading_route") in (None, "auto"):
            decision["grading_route"] = grading_route(question.get("type"))
