# app/service/ocr/aliyun_vision/helpers.py
"""业务辅助：图形描述 / 手写答案提取 / 端到端识别 / 答案匹配。"""
from __future__ import annotations

import base64
import re
from collections import Counter

import requests
from typing import Any, Dict, List

from app.core.logger import logger
from app.service.ocr.choice_answers import CHOICE_TYPES, option_map
from .settings import AliyunSettings
from .vision_api import call_vision_api, parse_json_response, provider_error_code


def _analyze_paper(api_key: str, image_base64, prompt: str,
                   token_collector=None, stage: str = "vision",
                   max_tokens: int = None, model: str = None) -> str:
    images = [image_base64] if isinstance(image_base64, str) else image_base64
    content = [{"type": "text", "text": prompt}]
    content.extend({"type": "image_url", "image_url": {"url": image}} for image in images)
    payload = {
        "model": model or AliyunSettings.VISION_MODEL,
        "messages": [{"role": "user", "content": content}],
        "temperature": 0.1,
        "max_tokens": max_tokens or AliyunSettings.VISION_MAX_TOKENS,
    }
    return call_vision_api(api_key, payload, timeout=AliyunSettings.VISION_TIMEOUT,
                           token_collector=token_collector, stage=stage)


def describe_figure(api_key: str, image_base64: str, subject_type: str = "通用",
                    token_collector=None) -> str:
    from app.service.ocr.subject_rules import subject_rule
    prompt = (AliyunSettings.FIGURE_PROMPTS.get(subject_type, AliyunSettings.FIGURE_PROMPTS["通用"])
              + "\n" + subject_rule(subject_type, "recognition"))
    return _analyze_paper(api_key, image_base64, prompt,
                          token_collector=token_collector, stage="vision_figure")


# 公式区域转写提示词：结构化切题会把纯公式当成图片，文本字段因此被截断，
# 这里用视觉模型把该图片区域转回公式文本，拼回题干。
_FORMULA_TRANSCRIBE_PROMPT = (
    "这是从一道数学试卷中裁出的一块图片区域，试卷切题接口没有读出其中的文字。\n"
    "请判断该区域是否包含数学公式或表达式（如指数、根号、分数、运算符、符号）。\n"
    "如果包含，只输出该公式内容（LaTeX），不要解释，不要写“公式：”等前缀；\n"
    "如果不包含公式（只是插图、装饰、表格等），只输出两个字：无"
)


def transcribe_formula(api_key: str, image_base64: str, token_collector=None) -> str:
    """
    把结构化切题中被当成图片的公式区域转写成文本（LaTeX）。

    返回空字符串表示未识别到公式，调用方应忽略。
    """
    try:
        text = _analyze_paper(api_key, image_base64, _FORMULA_TRANSCRIBE_PROMPT,
                              token_collector=token_collector, stage="vision_formula")
        return (text or "").strip()
    except Exception as e:  # 补全失败不影响切题主流程
        logger.warning("公式区域识别失败: %s", e)
        return ""


def extract_handwriting(api_key: str, image_base64: str, token_collector=None,
                        prompt: str = None, subject: str = None) -> str:
    """
    提取切片中的手写作答

    Args:
        api_key: DashScope API Key
        image_base64: 切片图片（data URI）
        token_collector: token 统计回调
        prompt: 自定义提示词；None 用默认的"只取最终答案"提示词。
                解答题应传入 AliyunSettings.HANDWRITING_PROMPT_LONG，
                以完整抄录推导过程（否则会被判"过程不完整"）。
    """
    try:
        is_long = prompt == AliyunSettings.HANDWRITING_PROMPT_LONG
        from app.service.ocr.subject_rules import subject_key, subject_rule
        target_prompt = prompt or AliyunSettings.HANDWRITING_PROMPT
        if prompt != AliyunSettings.CHOICE_HANDWRITING_PROMPT and subject_key(subject) not in ("", "Math"):
            target_prompt = (
                "只按原顺序完整抄录学生的手写作答。保留段落、多空顺序与标点，"
                "不要抄印刷材料或参考答案，不要解题、补写或纠正。看不清以 □ 标记，空白返回未作答。"
                if is_long else
                "按原顺序抄录全部作答空内的手写原文，逐空分开。不要抄印刷内容或纠正拼写，"
                "看不清以 □ 标记、空白返回未作答。"
            ) + "\n" + subject_rule(subject, "recognition")
        extra = {
            "token_collector": token_collector,
            "stage": "vision_handwriting",
            "max_tokens": (AliyunSettings.VISION_MAX_TOKENS_LONG if is_long else None),
        }
        if is_long:
            # 主观题用更强的 VL 模型；失败时回退默认模型，避免整题识别失败
            try:
                result = _analyze_paper(api_key, image_base64, target_prompt,
                                        model=AliyunSettings.VISION_MODEL_LONG,
                                        **extra)
            except Exception as model_err:
                logger.warning("长答题模型 %s 调用失败，回退 %s: %s",
                               AliyunSettings.VISION_MODEL_LONG,
                               AliyunSettings.VISION_MODEL, model_err)
                result = _analyze_paper(api_key, image_base64, target_prompt, **extra)
        else:
            result = _analyze_paper(api_key, image_base64, target_prompt, **extra)
        result = (result or "").strip()
        if result.startswith('"') and result.endswith('"'):
            result = result[1:-1]
        if result.startswith("'") and result.endswith("'"):
            result = result[1:-1]
        result = result.strip()
        if not result or result in ("无", "（无）", "(无)"):
            return ""
        if any(kw in result for kw in AliyunSettings.HANDWRITING_BLANK_KEYWORDS):
            return ""
        return result
    except Exception as e:
        logger.warning("提取手写答案失败: %s", e)
        return ""


def has_handwriting(api_key: str, image_base64: str, token_collector=None) -> bool:
    """
    二次确认：切片里是否真的存在学生手写笔迹

    用途：手写提取返回空字符串时，可能是"学生没写"，也可能是"模型没识别出来"。
    直接当成未作答会掩盖真实错误（假空白），所以先问一次视觉模型。

    Returns:
        True  = 有笔迹（应标记为识别失败，而不是未作答）
        False = 确认没有笔迹
    """
    try:
        result = _analyze_paper(
            api_key, image_base64, AliyunSettings.HANDWRITING_CHECK_PROMPT,
            token_collector=token_collector, stage="vision_handwriting_check",
        )
        answer = (result or "").strip().replace(" ", "").replace("\n", "")
        # 模型只需回答"有/无"，取前两个字判断，避免长篇解释干扰
        head = answer[:2]
        if "无" in head:
            return False
        if "有" in head:
            return True
        raise ValueError("笔迹复核未明确返回有或无")
    except Exception as e:
        logger.warning("手写笔迹二次确认失败: %s", e)
        raise


def recognize_and_analyze(api_key: str, image_base64: str, token_collector=None) -> Dict[str, Any]:
    payload = {
        "model": AliyunSettings.VISION_MODEL,
        "messages": [{"role": "user", "content": [
            {"type": "text", "text": AliyunSettings.END_TO_END_PROMPT},
            {"type": "image_url", "image_url": {"url": image_base64}},
        ]}],
        "temperature": 0.1,
        "max_tokens": AliyunSettings.VISION_MAX_TOKENS_LONG,
    }
    logger.info("调用通义千问视觉模型进行端到端试卷识别...")
    try:
        content = call_vision_api(api_key, payload, timeout=AliyunSettings.VISION_TIMEOUT_LONG,
                                  token_collector=token_collector, stage="vision_e2e")
    except requests.HTTPError as error:
        backup = AliyunSettings.VISION_MODEL_LONG
        if (error.response is None or error.response.status_code != 400
                or provider_error_code(error.response) == "Arrearage" or not backup or backup == payload["model"]):
            raise
        logger.warning("试卷视觉识别请求被主模型拒绝，改用备用视觉模型 %s", backup)
        payload["model"] = backup
        content = call_vision_api(api_key, payload, timeout=AliyunSettings.VISION_TIMEOUT_LONG,
                                  token_collector=token_collector, stage="vision_e2e_fallback")
    parsed = parse_json_response(content)
    questions = parsed.get("questions", [])
    for q in questions:
        q.setdefault("number", "?")
        q.setdefault("type", "未知")
        q.setdefault("content", "")
        q.setdefault("options", [])
        q.setdefault("formulas", [])
        q.setdefault("has_figure", False)
        q.setdefault("figure_description", None)
        q.setdefault("student_answer", None)
        q.setdefault("position", {})
        q.setdefault("crop_path", None)
    logger.info("端到端识别完成: %d 道题目", len(questions))
    return {"total_questions": len(questions), "questions": questions}


def match_answers(questions: List[dict], answer_text: str | List[str], *, targets=None) -> List[dict]:
    # 作用：逐页提取题号和文本区间，使用整卷题号计数核对唯一对应关系。
    # 目的：避免把重号或跨页续答错误归给其他题，缺少证据时保留未确认。
    targets = questions if targets is None else targets
    answer_text = answer_text or ""
    pages = [answer_text] if isinstance(answer_text, str) else answer_text
    pattern = re.compile(r"(?:^|\n)[^\S\n]*(\d{1,3})[^\S\n]*(?:[.．](?!\d)|[、)）])[^\S\n]*")
    page_number = r"第\s*\d+\s*页(?:\s*[/／]\s*共?\s*\d+\s*页)?|共\s*\d+\s*页"
    page_header = re.compile(
        page_number + r"|[\w（）()·\s]{0,40}(?:答题卡|答题纸|学校|中学|小学|学院)"
        r"|(?:学校|班级|姓名|考号|准考证号|座位号)\s*[:：]\s*[\w－-]{0,20}"
    )
    page_footer = re.compile(r"(?:\n[^\S\n]*(?:" + page_number + r")[^\S\n]*)+\Z")
    answer_parts: Dict[str, List[str]] = {}
    answer_pages: Dict[str, List[int]] = {}
    uncertain_boundaries = set()
    previous_last = None
    for page_index, page in enumerate(pages, start=1):
        if not page.strip():
            if previous_last:
                uncertain_boundaries.add(previous_last)
            continue
        page = page_footer.sub("", page.rstrip())
        matches = list(pattern.finditer(page))
        leading = page[:matches[0].start()] if matches else page
        if previous_last and any(line.strip() and not page_header.fullmatch(line.strip())
                                 for line in leading.splitlines()):
            uncertain_boundaries.add(previous_last)
        for index, match in enumerate(matches):
            end = matches[index + 1].start() if index + 1 < len(matches) else len(page)
            qno = str(int(match[1]))
            answer_parts.setdefault(qno, []).append(page[match.end():end].strip())
            answer_pages.setdefault(qno, []).append(page_index)
        previous_last = str(int(matches[-1][1])) if matches else None

    def number(question):
        value = str(question.get("number") or "").strip()
        return str(int(value)) if value.isdecimal() else value

    question_counts = Counter(number(question) for question in questions)
    for question in targets:
        qno = number(question)
        fragments = answer_parts.get(qno, ())
        question["answer_sheet_matched"] = False
        question["answer_sheet_confirmed_blank"] = False
        question.pop("answer_sheet_ambiguous", None)
        reason = "number_not_found"
        if (question.get("page_qualified_number") or qno in uncertain_boundaries or len(fragments) > 1
                or (fragments and (question_counts[qno] != 1 or question.get("number_adjusted")))):
            reason = ("cross_page_boundary" if qno in uncertain_boundaries else
                      "duplicate_card_number" if len(fragments) > 1 else "paper_number_conflict")
            question["student_answer"] = None
            question["answer_unconfirmed"] = True
            question["answer_sheet_ambiguous"] = True
            question["ocr_diagnostic"] = ("答题卡跨页作答边界未确认" if qno in uncertain_boundaries
                                           else "答题卡或试题题号存在重号或定位冲突，无法确认对应作答")
            if len(fragments) > 1:
                page_labels = "、".join(str(index) for index in dict.fromkeys(answer_pages[qno]))
                question["ocr_diagnostic"] += f"（答题卡第 {page_labels} 页出现重复题号）"
        elif fragments and fragments[0]:
            reason = "unique_number_match"
            question["student_answer"] = fragments[0]
            question["answer_sheet_matched"] = True
        else:
            question["student_answer"] = None
            question["answer_sheet_confirmed_blank"] = bool(fragments)
            if fragments:
                reason = "blank_at_number"
        question["answer_sheet_match"] = {
            "outcome": reason, "card_pages": answer_pages.get(qno, []), "fragment_count": len(fragments),
        }
        logger.info("答题卡匹配 question=%s card_pages=%s fragments=%d outcome=%s",
                    qno if qno.isdecimal() else "-", answer_pages.get(qno, []), len(fragments), reason)
    matched_count = sum(1 for q in questions if q.get("student_answer"))
    logger.info("答案匹配完成: %d/%d 道题有学生答案", matched_count, len(questions))
    return questions


def answer_card_pages(result, page_count):
    pages = result.get("answer_pages")
    if isinstance(pages, list) and len(pages) == page_count and all(isinstance(page, str) for page in pages):
        return pages
    if page_count == 1:
        return [result.get("answer_text") or result.get("text") or ""]
    return []


def apply_answer_card(questions, pages, provider, *, targets=None):
    targets = questions if targets is None else targets
    match_answers(questions, pages, targets=targets)
    for question in targets:
        answer = question["student_answer"] or ""
        # 作用：选择题只接收合法的字母选项。
        # 目的：避免把说明、串栏文字或单选多涂带入后续评分。
        if answer and question.get("type") in CHOICE_TYPES:
            compact = re.sub(r"[\s,，、;；]+", "", answer.upper())
            labels = option_map(question.get("options"))
            if (not re.fullmatch(r"[A-H]{1,8}", compact) or len(set(compact)) != len(compact)
                    or labels and not set(compact) <= labels.keys()
                    or question.get("type") == "单选题" and len(compact) != 1):
                answer = ""
                question["answer_sheet_matched"] = False
                question["answer_sheet_match"]["outcome"] = "invalid_choice_response"
                question["ocr_diagnostic"] = "答题卡选择题标记无法确认"
            else:
                answer = compact
        question["student_answer"] = question["handwriting_text"] = answer
        confirmed_blank = bool(question.get("answer_sheet_confirmed_blank"))
        question["answer_unconfirmed"] = not (answer or confirmed_blank)
        question["handwriting_status"] = "ok" if answer or confirmed_blank else "unreadable"
        if answer or confirmed_blank:
            question["handwriting_source"] = f"{provider}:answer_sheet"
        else:
            question.pop("handwriting_source", None)
            question.setdefault("ocr_diagnostic", "答题卡未匹配到可靠作答")
