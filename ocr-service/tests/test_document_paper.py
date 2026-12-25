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


def test_卷头说明与答题卡提示不算题目():
    body = docx_bytes([
        "说明：1．本试卷分第Ⅰ卷（选择题）和第Ⅱ卷（非选择题），满分150分。",
        "2．考试时间：120分钟。",
        "3．将第Ⅰ卷的答案代表字母填（涂）在答题卡上。",
        "第一节（共5小题；每小题1.5分，满分7.5分）",
        "1. What does the woman think of the man's suggestion?",
        "A. Timely. B. Unnecessary. C. Practical.",
    ])
    questions = parse_document_questions(body)
    assert [q["no"] for q in questions] == [1]
    assert questions[0]["type"] == "选择题"
    assert questions[0]["choices"] == ["A. Timely.", "B. Unnecessary.", "C. Practical."]
    assert questions[0]["score"] == 1.5


def test_题号与选项写在同一行():
    body = docx_bytes([
        "1. A. subject B. game C. lesson D. trade",
        "2. A. complex B. simple C. boring D. funny",
    ])
    questions = parse_document_questions(body)
    assert [len(q["choices"]) for q in questions] == [4, 4]
    assert questions[0]["choices"][2] == "C. lesson"


def test_第X部分卷头与每小题分值():
    body = docx_bytes([
        "第一部分 听力（共两节，满分30分）每小题1.5分",
        "1. What are the speakers talking about?",
        "A. A song.", "B. A hero.", "C. A hobby.",
    ])
    questions = parse_document_questions(body)
    assert len(questions) == 1
    assert questions[0]["score"] == 1.5
    assert questions[0]["type"] == "选择题"


def test_图片型PDF回退本地OCR(monkeypatch):
    import app.service.ocr.document_paper as parser

    monkeypatch.setattr(parser, "document_text", lambda body: "{#{QQABbQE0wgCQkBbACQ4rQQ3gCguYsIKjJIoEQVAHOEwLyAFIBIA=}#}")
    monkeypatch.setattr(parser, "_ocr_pdf_text", lambda body: "1. What is your name?\nA. Tom\nB. Jim\nC. Li\nD. Wang")
    questions = parser.parse_document_questions(b"%PDF-1.7 image-only")
    assert len(questions) == 1
    assert questions[0]["type"] == "选择题"
    assert questions[0]["choices"] == ["A. Tom", "B. Jim", "C. Li", "D. Wang"]


def test_图片型PDF走切题路由并生成共享结构(monkeypatch):
    import app.service.ocr.document_paper as parser
    import app.service.ocr.recognition_router as router

    monkeypatch.setattr(parser, "document_text", lambda body: "{#{QQABbQE0wgCQkBbACQ4rQQ3gCguYsIKjJIoEQVAHOEwLyAFIBIA=}#}")
    monkeypatch.setattr(parser, "_pdf_page_images", lambda body: [b"page-image"])
    calls = []

    def fake_route(image, **kwargs):
        calls.append(kwargs)
        return {
            "cut_provider": "local_qwen_paddle", "cut_route": "local", "cut_route_reason": None,
            "questions": [{"_page_text": "1. What is your name?\nA. Tom\nB. Jim\nC. Li\nD. Wang"}],
        }

    monkeypatch.setattr(router, "route_cut_page", fake_route)
    questions = parser.parse_document_questions(b"%PDF-1.7 image-only")
    assert calls[0]["cut_type"] == "snap_qa"
    assert questions[0]["number_key"] == "1"
    assert questions[0]["type_source"] == "rule"
    assert questions[0]["choices"] == ["A. Tom", "B. Jim", "C. Li", "D. Wang"]


def test_只有水印或空内容时给出明确错误():
    empty = docx_bytes([])
    watermark = docx_bytes(["{#{QQABbQE0wgCQkBbACQ4rQQ3gCguYsIKjJIoEQVAHOEwLyAFIBIA=}#}"] * 3)
    for body in (empty, watermark):
        try:
            parse_document_questions(body)
        except ValueError as error:
            assert "水印" in str(error)
        else:
            raise AssertionError("没有文字层时应抛出 ValueError")
