"""试卷文档（原生 PDF / Word）转题目列表。

用途：教师「布置作业」时上传试卷文件，系统抽文本并按题号切分成题目，
由教师在校对弹层里补齐答案与分值后再发布。优先用文档文字层，不做大模型调用；
文字层只有水印的图片型 PDF 会逐页跑本地 PaddleOCR 兜底（见 _ocr_pdf_text）。

局限：公式与图片在 DOCX 抽取阶段会变成占位符 `�`，需要教师在校对时人工补齐。
"""
from __future__ import annotations

import logging
import re

from .task.reference_documents import document_text

logger = logging.getLogger("ailearn")

QUESTION_START = re.compile(r"^(\d{1,3})\s*[、.．]\s*(.*)$")
OPTION_START = re.compile(r"^([A-G])\s*[、.．]\s*(.+)$")
SCORE = re.compile(r"[（(]\s*(\d+(?:\.\d+)?)\s*分\s*[）)]")
INLINE_ANSWER = re.compile(r"^(?:【答案】|答案\s*[:：])\s*(.+)$")
INLINE_SCORE = re.compile(r"(?:每题|每小题|每空)\s*(\d+(?:\.\d+)?)\s*分")
# 同一行写了多个选项：「A. Timely. B. Unnecessary. C. Practical.」
INLINE_OPTIONS = re.compile(r"(?<![A-Za-z])([A-G])\s*[、.．]\s*")
# 卷头说明、答题卡提示、听力指导语等，即使带编号也不是题目。
NOISE = re.compile(
    r"考试时间|答题卡|本试卷|注意事项|考生|准考证|考号|姓名|班级|监考|满分\s*\d+|"
    r"共\s*\d+\s*小题|每小题\s*\d|第\s*[ⅠⅡI]+\s*卷|"
    r"听下面|听第\s*\d+\s*段|每段录音|每段对话|最佳选项|请先将答案|注意[，,]|"
    r"写作词数|词数应为|书面表达|；\s*\d+\s*[、.．]"
)


def _split_inline_options(line: str) -> list[str]:
    """把一行里的多个选项拆成多条；不是「行首 A.」开头或不足两个选项时返回空列表。"""
    marks = list(INLINE_OPTIONS.finditer(line))
    if len(marks) < 2 or line[:marks[0].start()].strip():
        return []
    options = []
    for index, mark in enumerate(marks):
        end = marks[index + 1].start() if index + 1 < len(marks) else len(line)
        text = line[mark.end():end].strip()
        if text:
            options.append(f"{mark.group(1)}. {text}")
    return options
# 图片型 PDF 常只带一行水印文字（如学科网的 {#{QQAB...=}#}），不能当作可用文本。
WATERMARK = re.compile(r"^[{\[\(#][A-Za-z0-9+/=_\-{}#]{16,}[}\]\)#]$")

# 图片型 PDF 的本地 OCR 兜底：PaddleOCR 单页约 15 秒，页数上限用于兜住耗时。
MAX_OCR_PAGES = 20
OCR_DPI = 150
OCR_PAGE_TIMEOUT = 300


def _meaningful_lines(text: str) -> list[str]:
    """去掉空行和整行水印，返回可能含题干的行；用于区分「没有文字层」和「题号格式不匹配」。"""
    result = []
    for raw in text.splitlines():
        line = raw.strip()
        if not line or WATERMARK.match(line):
            continue
        if re.search(r"[A-Za-z\u4e00-\u9fff]{2}", line):
            result.append(line)
    return result


def _pdf_page_images(body: bytes) -> list[bytes]:
    """把 PDF 每页渲染成 PNG，供本地 OCR 识别；页数与加密状态在这里校验。"""
    import fitz

    with fitz.open(stream=body, filetype="pdf") as doc:
        if doc.needs_pass:
            raise ValueError("PDF 已加密，请先解除密码后重新上传")
        if not 0 < len(doc) <= MAX_OCR_PAGES:
            raise ValueError(
                "PDF 共 %d 页，图片型试卷自动识别最多支持 %d 页，请拆分后上传" % (len(doc), MAX_OCR_PAGES)
            )
        return [page.get_pixmap(dpi=OCR_DPI).tobytes("png") for page in doc]


def _ocr_page_text(image: bytes, index: int, total: int) -> str:
    """用独立子进程跑本地 PaddleOCR 提取单页文字，避免原生崩溃拖垮服务。"""
    import json
    import subprocess
    import sys
    import tempfile
    from pathlib import Path

    project_root = Path(__file__).resolve().parents[3]
    with tempfile.TemporaryDirectory(prefix="paper-ocr-") as tmp:
        image_path = Path(tmp) / "page.png"
        image_path.write_bytes(image)
        out_path = Path(tmp) / "result.json"
        proc = subprocess.run(
            [sys.executable, "-m", "app.service.ocr.local_worker", str(image_path), str(out_path), "0"],
            cwd=str(project_root), capture_output=True, timeout=OCR_PAGE_TIMEOUT,
        )
        if proc.returncode != 0 or not out_path.exists():
            logger.warning("图片型试卷第 %d/%d 页本地 OCR 失败 returncode=%s", index, total, proc.returncode)
            return ""
        return (json.loads(out_path.read_text("utf-8")).get("text") or "").strip()


def _ocr_pdf_text(body: bytes) -> str:
    """对没有文字层的 PDF 逐页本地 OCR，返回按页拼接的文本。"""
    images = _pdf_page_images(body)
    texts = []
    for index, image in enumerate(images, 1):
        text = _ocr_page_text(image, index, len(images))
        logger.info("图片型试卷本地 OCR 第 %d/%d 页，识别 %d 字", index, len(images), len(text))
        if text:
            texts.append(text)
    return "\n".join(texts)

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


PART_HEADER = re.compile(
    r"^(?:(第[一二三四五六七八九十]+(?:部分|节))|[一二三四五六七八九十]+)\s*[、.．:：]?\s*(.*)$")
PART_LETTER = re.compile(r"^[A-D]$")
# 行首题号：1. / 1、 / 「38    Use a paper planner…」（七选五、语法填空在正文里的编号）
NUMBER_LINE = re.compile(r"^(\d{1,3})(?:\s*[、.．]\s*|\s{2,})(.+)$")
# 正文中两侧带空格的题号：完形「From that    43   , Project Pantry…」
INLINE_BLANK = re.compile(r"(?<=\s)(\d{1,3})(?=\s)")
TOTAL_SCORE = re.compile(r"满分\s*(\d+(?:\.\d+)?)\s*分")
QUESTION_COUNT = re.compile(r"共\s*(\d+)\s*小题")


def _new_group(title: str) -> dict:
    return {"title": title, "material": [], "questions": {}, "shared": [], "score": 0.0,
            "total": 0.0, "section_type": None, "shared_options": False, "part": "",
            "min": 1, "count": 0}


def _question(group: dict, no: int) -> dict:
    return group["questions"].setdefault(no, {"no": no, "stem": "", "choices": [], "answer": "",
                                              "score": 0.0, "issue": ""})


def _blank_stems(line: str) -> list[tuple[int, str]]:
    """正文中以空格包围的题号 → 用所在句子作为小问题干，编号替换为空格线。"""
    found: list[tuple[int, str]] = []
    for match in INLINE_BLANK.finditer(line):
        no = int(match.group(1))
        if not 1 <= no <= 99 or any(no == item[0] for item in found):
            continue
        start = max(line.rfind(mark, 0, match.start()) for mark in ".。!?！？") + 1
        ends = [line.find(mark, match.end()) for mark in ".。!?！？"]
        ends = [end for end in ends if end != -1]
        end = min(ends) + 1 if ends else len(line)
        found.append((no, f"{line[start:match.start()]}____{line[match.end():end]}".strip()))
    return found


def _finalize(group: dict, fallback_no: int) -> tuple[dict, bool]:
    """把一个分组整理成 {title, material, questions}：补齐题型、分值、共享选项与写作题。"""
    questions = []
    shared = group["shared"]
    synthetic = False
    for no in sorted(group["questions"]):
        raw = group["questions"][no]
        choices = raw["choices"] or (shared if len(shared) >= 2 else [])
        stem = raw["stem"].strip()
        issue = raw["issue"] or ("缺少答案（学生版试卷常见，可留空发布，批改时自动求解或人工判分）"
                                 if not raw["answer"] else "")
        questions.append({
            "no": no,
            "type": _detect_type(stem, choices, group["section_type"]),
            "stem": stem,
            "choices": choices,
            "answer": raw["answer"],
            "score": raw["score"] or group["score"],
            "issue": issue,
        })
    for question in questions:
        if question["score"] <= 0:
            question["score"] = 5
            question["issue"] = (question["issue"] + "；" if question["issue"] else "") + "分值缺失，已按 5 分处理"
    material = "\n".join(group["material"]).strip()
    writing = "写作" in group["title"] or "写作" in group.get("part", "")
    if not questions and material and writing:
        score = group["total"] or group["score"] or 15
        questions.append({"no": fallback_no, "type": "解答题", "stem": material, "choices": [],
                          "answer": "", "score": score, "issue": "主观题，需人工判分"})
        material = ""
        synthetic = True
    return {"title": group["title"], "material": material, "questions": questions}, synthetic


def parse_document(body: bytes) -> list[dict]:
    """把文档切成「大题 → 材料 → 小问」三层结构。

    大题按「第X部分 / 第X节」切分，阅读理解再按 A/B/C/D 篇拆开；正文中带空格的题号
    （完形、语法填空、七选五）会反向生成小问，题干取编号所在句子。材料统一放在大题上，
    前端打印与校对都按「材料 + 小问」展示。
    """
    text = document_text(body)
    if not _meaningful_lines(text):
        # 图片型 PDF：文字层只有水印，改用本地 PaddleOCR 逐页识别后再按同一套规则切题。
        if body.startswith(b"%PDF-"):
            logger.info("文档没有可用文字层，改用本地 OCR 识别图片型 PDF")
            text = _ocr_pdf_text(body)
        if not _meaningful_lines(text):
            raise ValueError("文档只有图片或水印文字，本地 OCR 也没能识别出题目，请换更清晰的 PDF/Word 或改用拍照上传")
    groups = [_new_group("试卷题目")]
    part_title = ""
    score, total, section_type = 0.0, 0.0, None
    seen_max = 0

    def group_meta(title: str) -> dict:
        meta = {"score": score, "total": total, "section_type": section_type,
                "part": part_title, "min": seen_max + 1}
        count = QUESTION_COUNT.search(title)
        meta["count"] = int(count.group(1)) if count else 0
        return meta

    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        header = PART_HEADER.match(line)
        if header:
            if (header.group(1) or "").endswith("部分"):
                part_title = line
            per = INLINE_SCORE.search(line)
            whole = TOTAL_SCORE.search(line) or SCORE.search(line)
            score = float(per.group(1)) if per else 0.0
            total = float(whole.group(1)) if whole else 0.0
            section_type = _section_type(line)
            group = _new_group(line)
            group.update(group_meta(line))
            groups.append(group)
            continue
        if PART_LETTER.match(line) and "阅读" in part_title:
            group = _new_group(f"阅读 {line}")
            group.update(group_meta(line))
            groups.append(group)
            continue
        if "多余选项" in line:
            # 七选五：A–G 七个选项由整组共用，不能挂到最后一个小问上。
            groups[-1]["shared_options"] = True
        if NOISE.search(line):
            continue
        group = groups[-1]
        numbered = NUMBER_LINE.match(line)
        if numbered:
            no = int(numbered.group(1))
            # 只接受当前大题范围内的题号，挡掉卷头编号、写作提示里的 1．2．和材料中的干扰数字。
            if no < group["min"]:
                continue
            content = numbered.group(2)
            answer = ""
            inline_answer = INLINE_ANSWER.match(content)
            if inline_answer:
                content, answer = "", inline_answer.group(1)
            options = _split_inline_options(content)
            if options:
                content = ""
            question = _question(group, no)
            if content and not question["stem"]:
                question["stem"] = content
            if options:
                question["choices"].extend(options)
            if answer:
                question["answer"] = answer
            seen_max = max(seen_max, no)
            continue
        options = _split_inline_options(line)
        if not options:
            single = OPTION_START.match(line)
            if single and len(single.group(2)) <= 200:
                options = [f"{single.group(1)}. {single.group(2)}".strip()]
        if options:
            if group["shared_options"] or not group["questions"]:
                group["shared"].extend(options)
            else:
                group["questions"][max(group["questions"])]["choices"].extend(options)
            continue
        standalone_answer = INLINE_ANSWER.match(line)
        if standalone_answer:
            if group["questions"]:
                group["questions"][max(group["questions"])]["answer"] = standalone_answer.group(1).strip()
            continue
        for no, stem in _blank_stems(line):
            if no < group["min"]:
                continue
            question = _question(group, no)
            if not question["stem"]:
                question["stem"] = stem
            seen_max = max(seen_max, no)
        group["material"].append(INLINE_BLANK.sub("____", line))

    result = []
    next_no = seen_max
    for group in groups:
        item, synthetic = _finalize(group, next_no + 1)
        if synthetic:
            next_no += 1
        # 只有材料没有小问的分组（卷头、无题段落）不作为作业内容。
        if item["questions"]:
            result.append(item)
    sample = [line[:40] for line in (l.strip() for l in text.splitlines()) if line][:5]
    logger.info("试卷文档切题：文本 %d 字，大题 %d 个，小问 %d 道，行首示例=%s",
                len(text), len(result), sum(len(item["questions"]) for item in result), sample)
    return result


def parse_document_questions(body: bytes) -> list[dict]:
    """扁平化版本：只返回所有小问，供旧调用方与测试使用；空列表表示没有可识别题目。"""
    return [question for group in parse_document(body) for question in group["questions"]]
