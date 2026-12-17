"""试卷文档（原生 PDF / Word）转题目列表。

用途：教师「布置作业」时上传可复制文字的试卷文件，系统抽文本并按题号切分成题目，
由教师在校对弹层里补齐答案与分值后再发布。只做文本抽取与规则切分，不做 OCR、不调用大模型。

局限：扫描版 PDF（无文字层）抽不出内容，调用方会得到「未识别到题目」的明确报错；
公式与图片在 DOCX 抽取阶段会变成占位符 `�`，需要教师在校对时人工补齐。
"""
from __future__ import annotations

import re

from .task.reference_documents import document_text

QUESTION_START = re.compile(r"^(\d{1,3})\s*[、.．]\s*(.*)$")
OPTION_START = re.compile(r"^([A-D])\s*[、.．]\s*(.+)$")
SECTION = re.compile(r"^[一二三四五六七八九十]+\s*[、.．]\s*(.+)$")
SCORE = re.compile(r"[（(]\s*(\d+(?:\.\d+)?)\s*分\s*[）)]")
INLINE_ANSWER = re.compile(r"^(?:【答案】|答案\s*[:：])\s*(.+)$")
INLINE_SCORE = re.compile(r"每题\s*(\d+(?:\.\d+)?)\s*分")

TYPE_KEYWORDS = (("选择", "选择题"), ("填空", "填空题"), ("判断", "填空题"),
                 ("解答", "解答题"), ("计算", "解答题"), ("应用", "解答题"), ("简答", "解答题"))


def _section_type(title: str) -> str | None:
    for keyword, question_type in TYPE_KEYWORDS:
        if keyword in title:
            return question_type
    return None


def _detect_type(stem: str, choices: list[str], section_type: str | None) -> str:
    if len(choices) >= 2:
        return "选择题"
    if section_type in ("选择题", "填空题"):
        return section_type
    if "___" in stem or "＿＿" in stem:
        return "填空题"
    return "解答题"


def parse_document_questions(body: bytes) -> list[dict]:
    """把文档字节切成题目列表；没有可识别题目时返回空列表。"""
    text = document_text(body)
    lines = [line.strip() for line in text.splitlines()]
    questions: list[dict] = []
    section_type: str | None = None
    section_score: float = 0
    current: dict | None = None

    def close() -> None:
        nonlocal current
        if current is None:
            return
        stem = "\n".join(current["stem_lines"]).strip()
        current["stem"] = stem
        current["type"] = _detect_type(stem, current["choices"], current["section_type"])
        if not current["answer"]:
            current["issue"] = "缺少答案，请补全"
        questions.append({
            "no": current["no"],
            "type": current["type"],
            "stem": current["stem"],
            "choices": current["choices"],
            "answer": current["answer"],
            "score": current["score"],
            "issue": current["issue"],
        })
        current = None

    for line in lines:
        if not line:
            continue
        section = SECTION.match(line)
        if section and not QUESTION_START.match(line):
            close()
            title = section.group(1)
            section_type = _section_type(title)
            inline = INLINE_SCORE.search(title)
            section_score = float(inline.group(1)) if inline else 0
            continue
        start = QUESTION_START.match(line)
        # 题号必须递增，避免把选项里的数字或页码当成新题。
        if start and (current is None or int(start.group(1)) > current["no"]):
            close()
            body_text = start.group(2)
            answer = ""
            inline_answer = INLINE_ANSWER.match(body_text)
            if inline_answer:
                body_text, answer = "", inline_answer.group(1)
            score = section_score
            score_match = SCORE.search(body_text)
            if score_match:
                score = float(score_match.group(1))
                body_text = SCORE.sub("", body_text)
            current = {
                "no": int(start.group(1)),
                "stem_lines": [body_text] if body_text else [],
                "choices": [],
                "answer": answer,
                "score": score,
                "issue": "",
                "section_type": section_type,
            }
            continue
        if current is None:
            continue
        option = OPTION_START.match(line)
        if option and len(option.group(2)) <= 120:
            current["choices"].append(f"{option.group(1)}. {option.group(2)}".strip())
            continue
        inline_answer = INLINE_ANSWER.match(line)
        if inline_answer:
            current["answer"] = inline_answer.group(1).strip()
            continue
        current["stem_lines"].append(line)
    close()
    for question in questions:
        if question["score"] <= 0:
            question["score"] = 5
            question["issue"] = (question["issue"] + "；" if question["issue"] else "") + "分值缺失，已按 5 分处理"
    return questions
