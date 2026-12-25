"""试卷文档（原生 PDF / Word）转题目列表。

用途：教师「布置作业」时上传试卷文件，系统抽文本并按题号切分成题目，
由教师在校对弹层里补齐答案与分值后再发布。优先用文档文字层，不做大模型调用；
    文字层只有水印的图片型 PDF 会逐页走本地/火山切题路由（见 _ocr_pdf_text），
    再把识别文本交给同一套规则切分，避免文档与拍照两条路径产生两套题号/题型。

局限：公式与图片在 DOCX 抽取阶段会变成占位符 `�`，需要教师在校对时人工补齐。
"""
from __future__ import annotations

import logging
import os
import re
import shutil
import subprocess
import tempfile

from .task.reference_documents import document_text
from .question_matching import apply_question_structure, check_number_format

logger = logging.getLogger("ailearn")


def _render_docx_to_pdf(body: bytes) -> bytes:
    """Optional LibreOffice-based fallback; deployment must provide soffice."""
    candidates = [os.getenv("OCR_SOFFICE_BIN"), shutil.which("soffice"), shutil.which("libreoffice")]
    local_app_data = os.getenv("LOCALAPPDATA")
    if local_app_data:
        candidates.append(os.path.join(local_app_data, "Programs", "LibreOffice", "program", "soffice.exe"))
    executable = next((item for item in candidates if item and os.path.exists(item)), None)
    if not executable:
        raise ValueError("服务器未安装 LibreOffice，无法执行 Word 渲染兜底")
    with tempfile.TemporaryDirectory(prefix="ocr-doc-") as folder:
        source = os.path.join(folder, "paper.docx")
        with open(source, "wb") as target:
            target.write(body)
        subprocess.run(
            [executable, "--headless", "--convert-to", "pdf", "--outdir", folder, source],
            check=True, capture_output=True, timeout=int(os.getenv("OCR_SOFFICE_TIMEOUT", "120")),
        )
        pdf = os.path.join(folder, "paper.pdf")
        if not os.path.exists(pdf):
            raise ValueError("Word 渲染未生成 PDF")
        with open(pdf, "rb") as source_pdf:
            return source_pdf.read()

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

    # 图片型 PDF 的火山 Seed 兜底：限制页数，避免一次解析过慢和费用失控。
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
    """把 PDF 每页渲染成 PNG，供本地/火山切题路由识别；页数与加密状态在这里校验。"""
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
    """用本地优先/火山兜底的切题路由读取图片型 PDF 的单页文字。"""
    from app.service.ocr.recognition_router import route_cut_page

    try:
        result = route_cut_page(
            image, cut_type="snap_qa", page_index=index - 1, purpose="document_paper"
        )
        lines = []
        for question in result.get("questions") or []:
            if not isinstance(question, dict):
                continue
            text = question.get("_page_text") or question.get("content") or ""
            if isinstance(text, str) and text.strip():
                lines.append(text.strip())
        logger.info("图片型 PDF 第 %d/%d 页切题完成 题数=%d provider=%s route=%s reason=%s",
                    index, total, len(lines), result.get("cut_provider"),
                    result.get("cut_route"), result.get("cut_route_reason"))
        return "\n".join(lines)
    except Exception as error:
        logger.warning("图片型试卷第 %d/%d 页切题失败 error=%s", index, total, type(error).__name__)
        return ""


def _ocr_pdf_text(body: bytes) -> str:
    """对没有文字层的 PDF 逐页调用切题路由，返回按页拼接的文本。"""
    images = _pdf_page_images(body)
    texts = []
    for index, image in enumerate(images, 1):
        text = _ocr_page_text(image, index, len(images))
        logger.info("图片型试卷火山识别第 %d/%d 页，识别 %d 字", index, len(images), len(text))
        if text:
            texts.append(text)
    return "\n".join(texts)

TYPE_KEYWORDS = (("选择", "选择题"), ("填空", "填空题"), ("判断", "判断题"),
                 ("解答", "解答题"), ("计算", "计算题"), ("应用", "解答题"), ("简答", "解答题"))


def _section_type(title: str) -> str | None:
    for keyword, question_type in TYPE_KEYWORDS:
        if keyword in title:
            return question_type
    return None


def _detect_type(stem: str, choices: list[str], section_type: str | None) -> str:
    if len(choices) >= 2:
        return "选择题"
    if section_type in ("选择题", "填空题", "判断题", "计算题", "解答题"):
        return section_type
    if "___" in stem or "＿＿" in stem:
        return "填空题"
    return "解答题"


PART_HEADER = re.compile(
    r"^(?:(第[一二三四五六七八九十]+(?:部分|节))|[一二三四五六七八九十]+)\s*[、.．:：]?\s*(.*)$")
# 卷面题号前可能出现答题括号，如「( ) 21.」「（ ）21、」。
NUMBER_LINE = re.compile(r"^(?:[（(]\s*[)）]\s*)?(\d{1,3})(?:\s*[、.．]\s*|\s{2,})(.+)$")
PART_LETTER = re.compile(r"^([A-D])(?:[篇])?$")
# 行首题号：1. / 1、 / 「38    Use a paper planner…」（七选五、语法填空在正文里的编号）
# 正文中带空格的题号（完形/语篇填空），以及七选五的 ___36___ 形式。
INLINE_BLANK = re.compile(
    r"(?:_{2,}\s*(\d{1,3})\s*_{2,}|(?<=\s)(\d{1,3})(?=\s|$)|(\d{1,3})\s*\.?\s*_{2,})"
)
TOTAL_SCORE = re.compile(r"满分\s*(\d+(?:\.\d+)?)\s*分")
QUESTION_COUNT = re.compile(r"(?:共\s*)?(\d+)\s*小题")


def _scope_key(part_index: int, section_index: int, passage_label: str) -> str:
    key = f"p{part_index}"
    if section_index:
        key += f"-s{section_index}"
    if passage_label:
        key += f"-{passage_label.lower()}"
    return key


def _new_group(title: str, scope_path: list[dict] | None = None, scope_key: str = "") -> dict:
    return {"title": title, "material": [], "questions": {}, "shared": [], "score": 0.0,
            "total": 0.0, "section_type": None, "shared_options": False, "part": "",
            "min": 1, "count": 0, "scope_path": list(scope_path or []),
            "scope_key": scope_key or "doc"}


def _question(group: dict, no: int) -> dict:
    return group["questions"].setdefault(no, {"no": no, "stem": "", "choices": [], "answer": "",
                                              "score": 0.0, "issue": ""})


def _blank_stems(line: str) -> list[tuple[int, str]]:
    """正文中以空格包围的题号 → 用所在句子作为小问题干，编号替换为空格线。"""
    found: list[tuple[int, str]] = []
    for match in INLINE_BLANK.finditer(line):
        no = int(match.group(1) or match.group(2) or match.group(3))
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
        question = {
            "no": no,
            "type": _detect_type(stem, choices, group["section_type"]),
            "stem": stem,
            "choices": choices,
            "answer": raw["answer"],
            "score": raw["score"] or group["score"],
            "issue": issue,
        }
        question["number"] = no
        question["scope_path"] = list(group.get("scope_path") or [])
        question["scope_key"] = group.get("scope_key") or "doc"
        # 与图片链共用同一题号/题型结构；题目仍按大题分组的带 no 记录返回。
        apply_question_structure(question, content=stem, type_source="rule")
        questions.append(question)
    for question in questions:
        if question["score"] <= 0:
            question["score"] = 5
            question["issue"] = (question["issue"] + "；" if question["issue"] else "") + "分值缺失，已按 5 分处理"
    material = "\n".join(group["material"]).strip()
    writing = any(word in f"{group['title']} {group.get('part', '')}"
                  for word in ("写作", "书面表达", "作文"))
    if not questions and material and writing:
        score = group["total"] or group["score"] or 15
        questions.append({"no": fallback_no, "type": "作文题", "stem": material, "choices": [],
                          "answer": "", "score": score, "issue": "主观题，需人工判分"})
        questions[-1]["number"] = fallback_no
        questions[-1]["scope_path"] = list(group.get("scope_path") or [])
        questions[-1]["scope_key"] = group.get("scope_key") or "doc"
        apply_question_structure(questions[-1], content=material, type_source="rule")
        material = ""
        synthetic = True
    return {"title": group["title"], "material": material, "questions": questions,
            "scope_path": list(group.get("scope_path") or []),
            "scope_key": group.get("scope_key") or "doc",
            "declared_count": int(group.get("count") or 0)}, synthetic


def document_quality(groups: list[dict], declared_total: int) -> dict:
    """Report whether a document parser result covers its printed question counts."""
    actual_total = sum(len(group.get("questions") or []) for group in groups)
    issues = []
    if declared_total:
        if actual_total < declared_total:
            issues.append(f"声明题数 {declared_total}，实际解析 {actual_total}")
        elif actual_total > declared_total:
            issues.append(f"实际解析 {actual_total} 多于声明题数 {declared_total}")
    for group in groups:
        expected = int(group.get("declared_count") or 0)
        actual = len(group.get("questions") or [])
        if expected and actual != expected:
            issues.append(f"{group.get('title', '')[:30]} 声明 {expected} 题，实际 {actual} 题")
    return {"ok": not issues, "declared_total": declared_total,
            "actual_total": actual_total, "issues": issues}


def parse_document(body: bytes, *, _force_ocr: bool = False) -> list[dict]:
    """把文档切成「大题 → 材料 → 小问」三层结构。

    大题按「第X部分 / 第X节」切分，阅读理解再按 A/B/C/D 篇拆开；正文中带空格的题号
    （完形、语法填空、七选五）会反向生成小问，题干取编号所在句子。材料统一放在大题上，
    前端打印与校对都按「材料 + 小问」展示。
    """
    text = document_text(body)
    if _force_ocr:
        if not body.startswith(b"%PDF-"):
            raise ValueError("仅 PDF 支持渲染后切题兜底")
        text = _ocr_pdf_text(body)
    # LibreOffice 会把七选五的 ___36___ 拆成多行；重新拼回同一行。
    text = re.sub(r"_{2,}\s*\n\s*(\d{1,3})\s*\n\s*_{2,}", r"___\1___", text)
    # Word/PDF 文本层偶尔把「72.」抽成「7 2.」；只在后接填空线时合并。
    text = re.sub(r"(?<!\d)([1-9])\s+([0-9])(?=\s*[.．]\s*_{2,})", r"\1\2", text)
    if not _meaningful_lines(text):
        # 图片型 PDF：文字层只有水印，改用切题路由逐页识别后再按同一套规则切题。
        if body.startswith(b"%PDF-"):
            logger.info("文档没有可用文字层，改用本地优先/火山兜底切题识别图片型 PDF")
            text = _ocr_pdf_text(body)
        if not _meaningful_lines(text):
            raise ValueError("文档只有图片或水印文字，切题识别也没能识别出题目，请换更清晰的 PDF/Word 或改用拍照上传")
    groups = [_new_group("试卷题目", [], "doc")]
    part_title = ""
    score, total, section_type = 0.0, 0.0, None
    seen_max = 0
    part_index = section_index = passage_index = 0
    part_node = section_node = None
    scope_path = []

    def group_meta(title: str) -> dict:
        meta = {"score": score, "total": total, "section_type": section_type,
                "part": part_title, "min": 1, "scope_path": list(scope_path)}
        count = QUESTION_COUNT.search(title)
        meta["count"] = int(count.group(1)) if count else 0
        return meta

    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        header = PART_HEADER.match(line)
        if header:
            if re.match(r"^第[一二三四五六七八九十]+节", line):
                section_index += 1
                passage_index = 0
                section_node = {"kind": "section", "label": line, "ordinal": section_index}
                scope_path = [node for node in (part_node, section_node) if node]
                group_scope_key = _scope_key(part_index, section_index, "")
            else:
                part_index += 1
                section_index = passage_index = 0
                part_title = line
                part_node = {"kind": "part", "label": line, "ordinal": part_index}
                section_node = None
                scope_path = [part_node]
                group_scope_key = _scope_key(part_index, 0, "")
            per = INLINE_SCORE.search(line)
            whole = TOTAL_SCORE.search(line) or SCORE.search(line)
            score = float(per.group(1)) if per else 0.0
            total = float(whole.group(1)) if whole else 0.0
            section_type = _section_type(line)
            group = _new_group(line, scope_path, group_scope_key)
            group.update(group_meta(line))
            groups.append(group)
            continue
        letter_match = PART_LETTER.match(line)
        if letter_match and "阅读" in part_title:
            passage_index += 1
            letter = letter_match.group(1)
            passage_node = {"kind": "passage", "label": letter, "ordinal": passage_index}
            scope_path = [node for node in (part_node, section_node, passage_node) if node]
            group_scope_key = _scope_key(part_index, section_index, letter)
            group = _new_group(f"阅读 {letter}", scope_path, group_scope_key)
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
            part_level = bool(scope_path and scope_path[-1].get("kind") == "part")
            if part_level and no <= seen_max:
                continue
            # 每个作用域允许自己的起始题号（如 B 篇重新从 1 开始），但同作用域内必须递增。
            previous = max(group["questions"]) if group["questions"] else None
            if previous is not None and no <= previous:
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
        scope_title = f"{group['title']} {group.get('part', '')}"
        allow_space_blanks = any(word in scope_title for word in
                                 ("完形", "填空", "补全对话", "选词", "七选五"))
        blank_items = _blank_stems(line)
        if (not blank_items and "补全对话" in group["title"]
                and int(group.get("count") or 0) > len(group["questions"])
                and re.search(r"_{4,}", line)):
            previous = max(group["questions"]) if group["questions"] else group.get("min", 1) - 1
            next_no = previous + 1
            question = _question(group, next_no)
            question["stem"] = line
            seen_max = max(seen_max, next_no)
            blank_items = [(next_no, line)]
        if allow_space_blanks or "__" in line:
            for no, stem in blank_items:
                if (scope_path and scope_path[-1].get("kind") == "part"
                        and no <= seen_max):
                    continue
                previous = max(group["questions"]) if group["questions"] else None
                if previous is not None and no <= previous:
                    continue
                question = _question(group, no)
                if not question["stem"]:
                    question["stem"] = stem
                seen_max = max(seen_max, no)
        group["material"].append(INLINE_BLANK.sub("____", line))

    result = []
    declared_total = sum(int(group.get("count") or 0) for group in groups)
    next_no = seen_max
    for group in groups:
        item, synthetic = _finalize(group, next_no + 1)
        if synthetic:
            next_no += 1
        # 只有材料没有小问的分组（卷头、无题段落）不作为作业内容。
        if item["questions"]:
            result.append(item)
    quality = document_quality(result, declared_total)
    if (not quality["ok"] and not _force_ocr and body.startswith(b"%PDF-")
            and document_text(body).strip()):
        logger.warning("文档文字层解析不完整，改用渲染切题兜底：%s", quality["issues"][:3])
        try:
            ocr_result = parse_document(body, _force_ocr=True)
            ocr_quality = ocr_result[0].get("quality") if ocr_result else {}
            if (ocr_quality or {}).get("actual_total", 0) > quality["actual_total"]:
                return ocr_result
            logger.warning("PDF 视觉切题解析题数未超过文字层，保留文字层结果 actual=%d ocr=%d",
                           quality["actual_total"], (ocr_quality or {}).get("actual_total", 0))
        except Exception as error:
            logger.warning("PDF 切题兜底失败，保留文字层结果：%s", type(error).__name__)
    if not quality["ok"] and not _force_ocr and body.startswith(b"PK\x03\x04"):
        try:
            pdf_body = _render_docx_to_pdf(body)
            logger.info("Word 文档解析不完整，改用 LibreOffice 渲染后重走文档链路")
            return parse_document(pdf_body)
        except Exception as error:
            logger.warning("Word 渲染兜底不可用，保留部分结果并标质量异常：%s", type(error).__name__)
    for group in result:
        group["quality"] = quality
    check_number_format([question for item in result for question in item["questions"]])
    sample = [line[:40] for line in (l.strip() for l in text.splitlines()) if line][:5]
    logger.info("试卷文档切题：文本 %d 字，大题 %d 个，小问 %d 道，行首示例=%s",
                len(text), len(result), sum(len(item["questions"]) for item in result), sample)
    return result


def parse_document_questions(body: bytes) -> list[dict]:
    """扁平化版本：只返回所有小问，供旧调用方与测试使用；空列表表示没有可识别题目。"""
    return [question for group in parse_document(body) for question in group["questions"]]
