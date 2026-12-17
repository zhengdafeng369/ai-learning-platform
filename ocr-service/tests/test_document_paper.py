"""document_paper：原生 Word/PDF 试卷切题规则。

只覆盖纯文本抽取路径（DOCX 用标准库拼一个最小文档），不依赖真实试卷样例。
"""
import io
from zipfile import ZipFile, ZIP_DEFLATED

from app.service.ocr.document_paper import parse_document_questions

WORD = "{http://schemas.openxmlformats.org/wordprocessingml/2006/main}"


def docx_bytes(lines: list[str]) -> bytes:
    """按行拼一个最小 DOCX：每行一个段落，足以验证切题规则。"""
    paragraphs = "".join(
        f'<w:p><w:r><w:t xml:space="preserve">{line}</w:t></w:r></w:p>' for line in lines
    )
    xml = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        f'<w:document xmlns:w="{WORD[1:-1]}"><w:body>{paragraphs}</w:body></w:document>'
    )
    buffer = io.BytesIO()
    with ZipFile(buffer, "w", ZIP_DEFLATED) as doc:
        doc.writestr("word/document.xml", xml)
    return buffer.getvalue()


PAPER = [
    "一、选择题（每题3分，共3分）",
    "1. 已知函数 f(x)=x²，则 f(2) 的值为（  ）",
    "A. 2",
    "B. 3",
    "C. 4",
    "D. 5",
    "答案：C",
    "二、解答题（每题10分）",
    "2. 计算 1+1 的值，并说明理由。",
    "答案：2",
    "3. 求函数的最小值。",
]


def test_按题号切分并按小节取题型与分值():
    questions = parse_document_questions(docx_bytes(PAPER))
    assert [q["no"] for q in questions] == [1, 2, 3]
    choice, solve, missing_answer = questions
    assert choice["type"] == "选择题"
    assert choice["choices"] == ["A. 2", "B. 3", "C. 4", "D. 5"]
    assert choice["answer"] == "C"
    assert choice["score"] == 3
    assert solve["type"] == "解答题"
    assert solve["score"] == 10
    assert missing_answer["answer"] == ""
    assert "缺少答案" in missing_answer["issue"]


def test_分值缺失时按5分兜底并标记():
    questions = parse_document_questions(docx_bytes(["1. 简述光合作用的意义。", "答案：略"]))
    assert questions[0]["score"] == 5
    assert "分值缺失" in questions[0]["issue"]


def test_扫描版或空内容返回空列表():
    empty = docx_bytes([])
    assert parse_document_questions(empty) == []
