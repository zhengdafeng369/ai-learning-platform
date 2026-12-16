"""从本地参考资料与公开试卷页补全缺失的印刷材料。

【职责】
OCR 只拿到残缺题干、缺选项或图表描述时，按优先级依次尝试：
本地目录（OCR_REFERENCE_CATALOG）→ 内置校验版参考 → 共享题库/本地试卷索引
→ 授权归档目录（OCR_ZXXK_AUTHORIZED_ARCHIVE）→ 公开页面与学科网候选版本。

【边界】
- 只补"印刷材料"（题干、选项、标准答案、解析），不改学生作答；
- 学生作答、已核验答案的优先级始终高于网络补全；
- 每个来源的判定结果都写进 events，由 complete_references 统一落日志。

【失败行为】
网络、解析、数据库错误都只记录到 events（或一条 warning），
不向上抛异常，保证批改主流程可以继续。
"""
import json
import os
import re
import time
import unicodedata
from pathlib import Path
from xml.etree.ElementTree import ParseError
from zipfile import BadZipFile
from decimal import Decimal, InvalidOperation
from difflib import SequenceMatcher
from urllib.parse import urlsplit

import requests
from sqlalchemy import text
from sqlalchemy.exc import SQLAlchemyError
from bs4 import BeautifulSoup

from app.core.logger import logger
from app.service.ocr import question_bank
from app.service.ocr.choice_answers import (CHOICE_TYPES, option_map, split_stored_question,
                                            translate_answer, translate_student_choice)
from app.service.ocr.scoring import incomplete_subquestions
from app.service.ocr.subject_rules import canonical_subject, subject_key
from . import reference_http
from .constants import SUBJECT_CN_NAME
from .grading import stored_solution_steps
from .paper_discovery import (
    DOCUMENT_HOSTS, PUBLIC_HOSTS, discover_papers, discover_question_pages, discover_zxxk_papers, local_region, paper_title,
)
from .reference_documents import FILE_LIMIT, attachment_urls, document_text, file_url
from .zxxk_versions import cheapest_edition, edition_url, read_edition
from .printed_reference_index import (
    find_question_fragments, missing_index, read_paper_candidates, save_verified_paper,
)

PUBLIC_PAPERS = {"Math": ("https://zy.21cnjy.com/26015109",)}
HIGH_SCHOOL_MATH_PAPERS = ("https://zy.21cnjy.com/25935523", "https://zy.21cnjy.com/25912445")
WIDTH = {codepoint: codepoint - 0xFEE0 for codepoint in range(0xFF01, 0xFF5F)}
WIDTH.update(str.maketrans({"−": "-", "﹣": "-"}))
QUESTION_START = re.compile(r"(?m)^\s*(\d{1,3})[.．、]\s*")
OPTION = re.compile(r"(?m)(?:^|\s)([A-H])[.．、]\s*(.*?)(?=(?:\s[A-H][.．、])|\n|$)")
PRINTED_MATERIAL_REVIEW = ("区域内图表", "阿里云首读", "原卷题号", "原卷跨页题号",
                           "原卷中该题", "百度切题未", "印刷选项", "原卷题目跨页")
REFERENCE_DATA = Path(__file__).with_name("reference_data")
BUILTIN_REFERENCE = json.loads((REFERENCE_DATA / "henan-2026-math.json").read_text(encoding="utf-8"))
BUILTIN_LOCAL_REFERENCE = json.loads(
    (REFERENCE_DATA / "national-ii-four-page-verified.json").read_text(encoding="utf-8"))


def printed_material_pending(question):
    """判断这道题的印刷材料是否还需要补全。

    命中任一条件即为"待补"：已标记 printed_material_unconfirmed、题干为空、
    选择题还没有可用选项、或待复核原因属于印刷材料类（PRINTED_MATERIAL_REVIEW）。

    Args:
        question: 单题字典。

    Returns:
        True 表示需要继续找参考材料；False 表示印刷材料已可用。
    """
    return bool(question.get("printed_material_unconfirmed") or not question.get("content")
                or question.get("type") in CHOICE_TYPES and not option_map(_stem(question)[1])
                or (question.get("review_reason") or "").startswith(PRINTED_MATERIAL_REVIEW))


def _normalized(value):
    return re.sub(r"[\s\$，。,.：:；;？?]", "", unicodedata.normalize("NFC", value or "").translate(WIDTH))


def _blocks(value):
    starts = list(QUESTION_START.finditer(value))
    return {match[1]: value[match.end():starts[i + 1].start() if i + 1 < len(starts) else len(value)].strip()
            for i, match in enumerate(starts)}


def _split_options(block):
    options = [{"label": option[1], "text": option[2].strip()} for option in OPTION.finditer(block)]
    return (OPTION.split(block, maxsplit=1)[0].strip() if options else block), options


def _public_questions(html):
    intro = BeautifulSoup(html, "html.parser").select_one(".assets-intro")
    if intro is None:
        return {}
    return _parse_questions(intro.get_text("\n", strip=True))


def _parse_questions(document, *, electronic=False):
    inline_document = re.sub(r"【(答案|解答|解析|详解|分析|知识点|点睛|评注)】", r"〖\1〗", document)
    inline_document = re.split(r"(?m)^\s*[一二三四][、．.]\s*(?:单项)?选择题", inline_document, maxsplit=1)[-1]
    if "〖答案〗" in inline_document and not re.search(r"(?m)^\s*(?:数学试题)?参考答案\s*$", inline_document):
        questions = {}
        for number, block in _blocks(inline_document.split("1 / 1", 1)[0]).items():
            printed, marker, details = block.partition("〖答案〗")
            printed = re.split(r"(?m)^[一二三四]、", printed, maxsplit=1)[0]
            stem, options = _split_options(printed.strip())
            chunks = re.split(r"〖([^〗]+)〗", "〖答案〗" + details)
            fields = dict(zip(chunks[1::2], chunks[2::2]))
            steps = next((fields[field].strip() for field in ("解答", "详解", "解析", "分析")
                          if fields.get(field, "").strip()), "")
            questions[number] = {"content": stem, "options": options,
                                 "type": "单选题" if options else None,
                                 "standard_answer": fields["答案"].strip() if marker else None,
                                 "solution_steps": steps.splitlines() if steps else []}
        return _classify_electronic(questions) if electronic else questions
    sections_of_document = re.split(r"(?m)^\s*(?:[^\n]{0,28}(?:试题|试卷))?(?:参考答案(?:与解析)?|答案及(?:解析|评分标准))\s*[:：]?\s*$",
                                    document, maxsplit=1)
    paper = sections_of_document[0]
    key = sections_of_document[1] if len(sections_of_document) == 2 else ""
    paper = re.split(r"(?m)^\s*注意事项", paper, maxsplit=1)[-1]
    paper = re.split(r"一、选择题", paper, maxsplit=1)[-1]
    choices = {}
    for table in re.finditer(r"题号\s+((?:\d+\s+)+)答案\s+([A-H]+(?:\s+[A-H]+)*)(?![A-Za-z])", key):
        numbers, answers = (value.split() for value in table.groups())
        if len(numbers) == len(answers):
            choices.update(zip(numbers, answers))
    solutions = _blocks(key)
    sections = re.search(r"选择题（每小题(\d+)分，共(\d+)分）.*?填空题（每小题(\d+)分，共(\d+)分）",
                         key, re.S)
    choice_count = fill_end = 0
    if sections and int(sections[1]) and int(sections[3]):
        choice_count = int(sections[2]) // int(sections[1])
        fill_end = choice_count + int(sections[4]) // int(sections[3])
    questions = {}
    for number, block in _blocks(paper).items():
        block = re.split(r"(?m)^[一二三四]、", block, maxsplit=1)[0].strip()
        stem, options = _split_options(block)
        explicit_score = re.match(r"^[（(](\d+(?:\.\d+)?)分[）)]", stem)
        number_value = int(number)
        kind, score = None, None
        if 0 < number_value <= choice_count:
            kind, score = "单选题", sections[1]
        elif choice_count < number_value <= fill_end:
            kind, score = "填空题", sections[3]
        elif explicit_score:
            kind, score = "问答题", explicit_score[1]
        solution = solutions.get(number, "")
        answer, explanation = (re.search(r"(?m)^\s*(?:【答案】|答案[:：])[^\S\n]*([^\n]+)", solution),
                               re.search(r"(?ms)^\s*(?:【解析】|解析[:：]|解答[:：])\s*(.+)", solution))
        if electronic and not kind:
            kind = "单选题" if options else "问答题"
        steps = explanation[1].strip().splitlines() if explanation else []
        if electronic and not steps:
            lines = [line.strip() for line in solution.splitlines()]
            if any(re.search(r"∵|∴|因为|所以|由.+得|代入|证明[:：]|方法\s*\d", line) for line in lines):
                steps = [line for line in lines if line and not re.fullmatch(r"[（(]?\d+分[）)]?", line)
                         and not re.match(r"[（(]注|.*参考答案\s*第", line)]
        questions[number] = {"content": stem, "options": options,
                             "standard_answer": choices.get(number) or (answer[1].split("【解析】", 1)[0].strip() if answer else None),
                             "solution_steps": steps,
                             "scoring_reference": solution or None, "type": kind, "score": score}
    return _classify_electronic(questions) if electronic else questions


def _classify_electronic(questions):
    for question in questions.values():
        # A damaged text layer or a missing figure is insufficient to replace OCR material.
        content = question["content"]
        options = question["options"]
        readable = not re.search(r"[�\ue000-\uf8ff]|\(cid:\d+\)|如[图表]|见[图表]|下[图表]|示意图", content)
        question["material_complete"] = bool(
            readable and len(_stem_text(content)) >= 12
            and not incomplete_subquestions(content)
            and (not options or option_map(options) and all("�" not in opt["text"] for opt in options)))
        question["electronic_original"] = True
    return questions


def _fetch_public(url, limit):
    """抓取公开页面或附件（不跟随重定向，带总时长与体积上限）。

    Args:
        url: 目标地址（白名单由调用方 _read_public / _read_original 校验）。
        limit: 允许读取的最大字节数。

    Returns:
        (body, "parsed") 成功；失败返回 (None, 原因码)，原因码为
        http_<状态码> / read_deadline / page_too_large。
        网络异常照旧向上抛 requests.RequestException，由调用方转成失败码。

    副作用：发起外部 HTTP 请求；开始、失败、成功都打印一条日志（只记 host，
    不打印 query，避免把签名参数写进日志）。
    """
    started = time.monotonic()
    host = urlsplit(url).netloc
    logger.info("外部页面抓取开始 host=%s limit=%d", host, limit)
    with reference_http.get(url, timeout=(3, 5), stream=True, allow_redirects=False) as response:
        if response.status_code != 200:
            logger.warning("外部页面抓取失败 host=%s status=%d 耗时=%dms", host, response.status_code,
                           (time.monotonic() - started) * 1000)
            return None, f"http_{response.status_code}"
        body = bytearray()
        for chunk in response.iter_content(16384):
            if time.monotonic() - started > 8:
                logger.warning("外部页面抓取超时（读取超过 8s）host=%s 已读=%d 字节", host, len(body))
                return None, "read_deadline"
            body.extend(chunk)
            if len(body) > limit:
                logger.warning("外部页面抓取超限 host=%s limit=%d", host, limit)
                return None, "page_too_large"
    logger.info("外部页面抓取完成 host=%s bytes=%d 耗时=%dms", host, len(body),
                (time.monotonic() - started) * 1000)
    return bytes(body), "parsed"


def _document_hosts():
    configured = os.getenv("OCR_REFERENCE_DOCUMENT_HOSTS", "").split(",")
    return frozenset((*PUBLIC_HOSTS, *DOCUMENT_HOSTS, *(host.strip().lower() for host in configured if host.strip())))


def _read_original(url, hosts):
    """读取电子原卷/参考答案附件并转成纯文本。

    Args:
        url: 附件地址。
        hosts: 允许的附件域名集合。

    Returns:
        (document_text, "parsed")；失败时 ("" , 原因码)，原因码包括
        unsupported_attachment / http_* / read_deadline / page_too_large /
        网络失败码 / attachment_parse_failed / attachment_text_missing。
        不抛异常。

    副作用：可能发起外部 HTTP 请求（并发出一行成功或失败日志）。
    """
    if not file_url(url, hosts):
        logger.warning("附件跳过：域名不在白名单 host=%s", urlsplit(url).netloc)
        return "", "unsupported_attachment"
    try:
        body, status = _fetch_public(url, FILE_LIMIT)
        if body is None:
            logger.warning("附件读取失败 host=%s reason=%s", urlsplit(url).netloc, status)
            return "", status
        document = document_text(body)
    except requests.RequestException as error:
        logger.warning("附件读取网络异常 host=%s error=%s", urlsplit(url).netloc, type(error).__name__)
        return "", reference_http.failure_code(error)
    except (ValueError, RuntimeError, KeyError, BadZipFile, ParseError):
        logger.warning("附件解析失败 host=%s", urlsplit(url).netloc)
        return "", "attachment_parse_failed"
    if not document.strip():
        logger.warning("附件无可用文本 host=%s", urlsplit(url).netloc)
        return "", "attachment_text_missing"
    logger.info("附件解析完成 host=%s 文本长度=%d", urlsplit(url).netloc, len(document))
    return document, "parsed"


def _read_zxxk_archive(url, archive):
    """Read a previously acquired bundle from an operator-managed directory."""
    resource_id = Path(urlsplit(url).path).stem
    root = (archive / resource_id).resolve()
    if not root.is_relative_to(archive):
        return {}, "zxxk_archive_unreadable"
    exam = next((root / name for name in ("paper.pdf", "paper.docx") if (root / name).is_file()), None)
    key = next((root / name for name in ("answers.pdf", "answers.docx") if (root / name).is_file()), None)
    if exam is None:
        return {}, "zxxk_archive_missing"
    try:
        documents = []
        for path in filter(None, (exam, key)):
            path = path.resolve()
            if not path.is_relative_to(root):
                return {}, "zxxk_archive_unreadable"
            with path.open("rb") as file:
                content = file.read(FILE_LIMIT + 1)
            if len(content) > FILE_LIMIT:
                return {}, "zxxk_archive_unreadable"
            body = document_text(content)
            if not body:
                return {}, "zxxk_archive_unreadable"
            documents.append(body)
        combined = documents[0]
        if key is not None:
            combined += "\n参考答案\n" + documents[1]
        questions = _parse_questions(combined, electronic=True)
        if questions:
            return questions, "zxxk_archive_read"
    except (OSError, ValueError, RuntimeError, KeyError, BadZipFile, ParseError):
        pass
    return {}, "zxxk_archive_unreadable"


def _read_public(url, *, edition=None):
    """读取一个公开来源（电子原件、附件或学科网页面）并解析出题目。

    Args:
        url: 来源地址，需命中附件白名单或 PUBLIC_HOSTS。
        edition: 可选字典，命中学科网页面时由 read_edition 回填版本信息
            （价格、附件数、失败附件等）。

    Returns:
        (questions, status)：questions 为 {题号: 题目字典} 或 None；
        status 为 electronic_original / cached_public_text / parsed /
        unsupported_public_page / page_too_large / no_public_exam_text 等，
        直接写进补全 events，不抛异常。

    副作用：可能读本地页面缓存（命中则不发网络请求）或发起外部请求。
    """
    target = urlsplit(url)
    hosts = _document_hosts()
    if file_url(url, hosts):
        document, _ = _read_original(url, hosts)
        original = _parse_questions(document, electronic=True) if document else {}
        for question in original.values():
            question["source_urls"] = [url]
        return original, "electronic_original" if original else "original_unreadable"
    if target.scheme != "https" or target.netloc not in PUBLIC_HOSTS or target.query or target.fragment:
        return None, "unsupported_public_page"
    cache_dir = os.getenv("OCR_REFERENCE_PAGE_CACHE_DIR")
    cache = (Path(cache_dir) / (target.path[1:] + ".html")
             if cache_dir and target.netloc == "zy.21cnjy.com" and re.fullmatch(r"/\d+", target.path) else None)
    origin = "parsed"
    if cache and cache.is_file():
        logger.info("命中本地页面缓存 host=%s file=%s", target.netloc, cache.name)
        with cache.open("rb") as cached:
            body = cached.read(1_500_001)
        if len(body) > 1_500_000:
            logger.warning("本地页面缓存超限 host=%s file=%s", target.netloc, cache.name)
            return None, "page_too_large"
        origin = "cached_public_text"
    else:
        logger.info("未命中本地页面缓存，转外部抓取 host=%s", target.netloc)
        body, origin = _fetch_public(url, 1_500_000)
        if body is None:
            return None, origin
    soup = BeautifulSoup(body, "html.parser")
    if edition is not None:
        edition.update(read_edition(soup, url))
    files = attachment_urls(url, soup, hosts)
    failed_attachments = []
    if edition is not None:
        edition["failed_attachments"] = failed_attachments
    for file, answer_file in files:
        if answer_file:
            continue
        document, reason = _read_original(file, hosts)
        if not document:
            failed_attachments.append((file, reason))
            continue
        key_urls = [key_url for key_url, is_key in files if is_key]
        if (len(files) == 2 and len(key_urls) == 1
                and not re.search(r"参考答案|答案及评分标准|〖答案〗", document)):
            key, reason = _read_original(key_urls[0], hosts)
            if not key:
                failed_attachments.append((key_urls[0], reason))
            if key:
                document += "\n" + ("" if re.search(r"(?m)^.*(?:参考答案|答案及评分标准)\s*$", key)
                                     else "参考答案\n") + key
        original = _parse_questions(document, electronic=True)
        if original:
            for question in original.values():
                question["source_urls"] = [file, url]
            logger.info("公开来源解析出电子原件 host=%s 题数=%d", target.netloc, len(original))
            return original, "electronic_original"
    parsed = _public_questions(bytes(body))
    if parsed:
        reference = BUILTIN_REFERENCE
        if url == reference["paper_url"]:
            for number, supplement in reference["questions"].items():
                if number in parsed:
                    parsed[number].update(supplement, anchor_content=parsed[number]["content"],
                                          verified_transcription=True)
    logger.info("公开来源解析结束 host=%s 题数=%d outcome=%s", target.netloc, len(parsed or {}),
                origin if parsed else "no_public_exam_text")
    return parsed, origin if parsed else "no_public_exam_text"


def _stem(question):
    stem, inline_options = split_stored_question(question.get("content"))
    return stem, question.get("options") or inline_options


def _stem_text(stem):
    stem = re.sub(r"^[（(]\s*\d+(?:\.\d+)?\s*分\s*[）)]", "", stem or "")
    for latex, printed in ((r"\triangle", "△"), (r"\angle", "∠"), (r"^{\circ}", "°"), (r"\circ", "°")):
        stem = stem.replace(latex, printed)
    return _normalized(stem.replace("′", "'"))


def _anchor(current, candidate):
    current = _stem_text(current)
    candidate = _stem_text(candidate)
    return len(current) >= 24 and current == candidate


_SECOND_PART = re.compile(r"[（(]\s*2\s*[）)]")


def _first_part_signature(stem, number):
    """Normalize the supported print and LaTeX forms without dropping math operators."""
    # OCR can repeat the printed question number and score before the first subquestion.
    header = rf"^\s*(?:(?:[（(]\s*\d+(?:\.\d+)?\s*分\s*[）)]|{re.escape(number)}\s*[.．、])\s*)+(?=[（(]\s*1\s*[）)])"
    stem = re.sub(header, "", stem)
    stem = stem.replace(r"\pi", "π")
    stem = re.sub(r"\\sqrt\{\\frac\{(\d+)\}\{(\d+)\}\}", r"√(\1/\2)", stem)
    stem = re.sub(r"\^(?:\{(-?\d+)\}|\((-?\d+)\))", lambda m: "^" + (m[1] or m[2]), stem)
    return _stem_text(stem)



def _paper_anchors(questions, candidates):
    return sorted({str(q["number"]) for q in questions
                             if any(_anchor(_stem(q)[0], candidates.get(str(q["number"]), {}).get(field))
                                    for field in ("content", "anchor_content"))})


def _indexed_edition_matches(questions, candidates):
    anchors = set()
    for question in questions:
        if question.get("page_qualified_number"):
            continue
        number = str(question["number"])
        candidate = candidates.get(number)
        if not candidate:
            continue
        stem, options = _stem(question)
        expected, expected_options = _stem(candidate)
        if not _anchor(stem, expected):
            continue
        observed, original = option_map(options), option_map(expected_options)
        if observed and original and observed != original:
            return False
        if not expected_options or observed and observed == original:
            anchors.add(number)
    return len(anchors) >= 3


def _set_original_display(question, candidate, source):
    if question.get("original_display_content") or not (source.startswith("local:") or urlsplit(source).scheme == "https"):
        return
    stem, options = _stem(candidate)
    if (not stem or len(_stem_text(stem)) < 12 or re.search(r"[�\ue000-\uf8ff]|\(cid:\d+\)", stem)
            or incomplete_subquestions(stem)
            or options and not option_map(options)
            or candidate.get("type") in CHOICE_TYPES and not options):
        return
    question["original_display_content"] = "\n".join(
        [stem, *(f"【选项】{item['label']}. {item['text']}" for item in options)])[:16000]


def _apply(questions, pending, source, candidates, events, *, local, matches=None, recover_missing=False,
           verified_paper=False, display_only=False):
    """用一个来源的候选题库，逐题校验并补全印刷材料。

    只对 pending 指定的题目下标操作；先按题号锚点判定"整卷是否同版"
    （网络来源要求至少 3 个独立锚点），再逐题做题干/选项一致性校验，
    只有通过校验的字段才会写回，并把每道题的判定写进 events。

    Args:
        questions: 题目列表（原地修改）。
        pending: 需要处理的下标序列。
        source: 来源标识（"local:<id>" 或来源 URL），写入 reference_source。
        candidates: 该来源的候选题库 {题号: 题目字典}。
        events: 判定事件列表（原地追加，供 complete_references 统一落日志）。
        local: 是否本地来源（本地来源放宽整卷锚点要求）。
        matches: 题库复用匹配结果，补全题干/选项后要按题号剔除失效匹配。
        recover_missing: 是否用该来源补回完全缺失的题。
        verified_paper: 该来源是否已由整卷指纹确认同版。
        display_only: 只补展示用的原卷内容，不改判分相关字段。

    Returns:
        None（结果全部体现在 questions 与 events 上）。

    副作用：原地修改 questions，可能剔除 matches 中的失效项；不调用外部接口。
    """
    anchor_numbers = _paper_anchors(questions, candidates)
    anchors = len(anchor_numbers)
    same_edition = verified_paper or anchors >= 3
    # Require several independent exact anchors for web supplement, even if the title matches.
    if not local and not same_edition:
        events.append({"source": source, "result": "paper_not_verified", "anchors": anchors})
        return
    events.append({"source": source, "result": "paper_checked", "anchors": anchors,
                   "anchor_numbers": anchor_numbers, "verified_image_fingerprint": verified_paper})
    for index in pending:
        q = questions[index]
        number = str(q["number"])
        qualified = q.get("page_qualified_number")
        candidate = candidates.get(str(q["original_number"]) if qualified else number)
        if not candidate:
            events.append({"source": source, "number": number, "result": "question_not_found"})
            continue
        stem, options = _stem(q)
        expected = candidate.get("content") or ""
        current_text, expected_text = _stem_text(stem), _stem_text(expected)
        exact = bool(current_text and current_text == expected_text)
        if qualified and (not exact or option_map(options) != option_map(candidate.get("options"))):
            events.append({"source": source, "number": number, "result": "stem_mismatch"})
            continue
        second_part = _SECOND_PART.search(expected)
        first_part = _first_part_signature(stem, number) if second_part else ""
        electronic = bool(same_edition and candidate.get("electronic_original"))
        trusted_transcription = candidate.get("verified_transcription") or (electronic and candidate.get("material_complete"))
        verified_continuation = bool(trusted_transcription and first_part
                                     and first_part == _first_part_signature(expected[:second_part.start()], number))
        continuation = (same_edition and incomplete_subquestions(stem) and not incomplete_subquestions(expected)
                        and (verified_continuation or
                             local and len(current_text) >= 24 and expected_text.startswith(current_text)))
        if not (local or verified_paper or exact or continuation) and current_text:
            observed_numbers = re.findall(r"\d+", current_text)
            edition_numbers = re.findall(r"\d+", expected_text)
            if observed_numbers and edition_numbers[:len(observed_numbers)] != observed_numbers:
                events.append({"source": source, "number": number, "result": "stem_mismatch"})
                continue
        verified_material = bool(candidate.get("material_complete")
                                 and (local or candidate.get("verified_transcription") or electronic))
        printed_review = printed_material_pending(q)
        partial_stem = (same_edition and verified_material and printed_review and len(current_text) >= 24
                        and expected_text.startswith(current_text))
        # A verified edition can restore a damaged numbered item without requiring the
        # broken OCR text to equal its source. Use only explicitly complete material
        # or intact, self-contained choice text with all of its options.
        original_extends_ocr = (electronic and verified_material and current_text
                                and len(expected_text) > len(current_text)
                                and expected_text.startswith(current_text))
        original_corrects_ocr = (electronic and verified_material and not exact
                                 and min(len(current_text), len(expected_text)) >= 24
                                 and SequenceMatcher(None, current_text, expected_text, autojunk=False).ratio() >= 0.85)
        restored_material = (same_edition and not q.get("reference_printed_material")
                             and (printed_review or original_extends_ocr or original_corrects_ocr
                             or verified_paper and verified_material and not exact)
                             and not continuation and bool(expected_text)
                             and (verified_material or (not re.search(r"如[图表]|[图表]中|下[图表]|见[图表]|示意图", expected)
                                  and len(expected_text) >= 16 and len(candidate.get("options") or []) >= 2
                                  and all(option.get("text") for option in candidate["options"]))))
        verified_numbered_reference = (verified_paper and candidate.get("verified_transcription")
                                       and candidate.get("standard_answer") and candidate.get("solution_steps"))
        if not (exact or continuation or partial_stem or restored_material or verified_numbered_reference):
            events.append({"source": source, "number": number, "result": "stem_mismatch"})
            continue
        if same_edition and (continuation or restored_material
                             or exact and option_map(options) == option_map(candidate.get("options"))):
            _set_original_display(q, candidate, source)
        if display_only:
            continue
        changed = []
        original_options = options
        if continuation:
            q["content"] = stem.rstrip() + "\n" + expected[second_part.start():] if second_part else expected
            if not q.get("review_reason") or q["review_reason"].startswith("只识别到第（1）问"):
                q["review_reason"] = "已补全续题题干，仍需确认学生续答"
            changed.append("content")
        elif partial_stem or restored_material:
            q["content"] = expected
            q["use_printed_formulas"] = False
            q["reference_printed_material"] = True
            if (not option_map(options) or verified_material) and option_map(candidate.get("options")):
                q["options"] = options = candidate["options"]
            if candidate.get("type") and q.get("type") == "未知":
                q["type"] = candidate["type"]
            changed.append("content")
        reference_options = option_map(candidate.get("options"))
        observed_options = option_map(options)
        if (exact and same_edition and q.get("type") in CHOICE_TYPES and reference_options
                and len(reference_options) > len(observed_options)
                and all(reference_options.get(label) == value for label, value in observed_options.items())):
            q["options"] = options = candidate["options"]
            changed.append("options")
        if "options" in changed and q.get("type") in CHOICE_TYPES and q.get("student_answer"):
            q.setdefault("_original_student_choice", q["student_answer"])
            translated = translate_student_choice(q["student_answer"], original_options, options,
                                                  q["type"] == "多选题")
            q["student_answer"] = translated or ""
            if not translated:
                q["answer_unconfirmed"] = True
                q["ocr_diagnostic"] = "原卷选项已补全，无法按内容核对学生所选字母"
        if "content" in changed or "options" in changed:
            if matches is not None:
                matches.pop(index, None)
            # An answer label or solution belongs to the exact printed version it came from.
            for field in ("published_answer", "reference_solution_steps", "reference_knowledge_points",
                          "scoring_reference", "reference_source", "_verified_answers", "_verified_public_conflict",
                          "_verified_reference_identity", "_verified_continuation_stem"):
                q.pop(field, None)
        if (local or verified_material) and candidate.get("figure_description") and (
                not q.get("figure_description") or restored_material):
            q["figure_description"] = candidate["figure_description"]
            q["use_figure_description"] = True
            q["reference_figure_description"] = candidate["figure_description"]
            changed.append("figure_description")
        # 共享题库只接受已核对版本的印刷材料。复用宽松的 OCR 对比可能把两个公式视为相同。
        verified_original = bool(same_edition and (verified_paper or electronic)
                                 and (restored_material or stem.strip() == expected.strip()))
        if verified_original or (continuation and verified_continuation):
            q["_verified_reference_identity"] = True
        if continuation and verified_continuation:
            q["_verified_continuation_stem"] = stem
        answer = candidate.get("standard_answer")
        if answer and q.get("type") in CHOICE_TYPES:
            answer = translate_answer(answer, candidate.get("options"), options, q["type"] == "多选题")
        # A reuse match was computed from the OCR fragment before adding the continuation.
        # Its key and steps cannot establish the complete question's reference details.
        saved = None if continuation or restored_material else (matches or {}).get(index)
        existing_answer = q.get("published_answer") or (saved.answer if saved else None)
        kind = q.get("type")
        answer_conflict = bool(answer and existing_answer and
                               question_bank.answer_identity(answer, kind) !=
                               question_bank.answer_identity(existing_answer, kind))
        if answer and not q.get("published_answer") and (not existing_answer or answer_conflict):
            if answer_conflict:
                events.append({"source": source, "number": number, "result": "bank_answer_replaced_by_paper"})
            q["published_answer"] = answer
            if matches is not None:
                matches.pop(index, None)
            changed.append("standard_answer")
        elif answer_conflict:
            events.append({"source": source, "number": number, "result": "answer_conflict_kept_higher_priority"})
        elif candidate.get("standard_answer") and not answer:
            events.append({"source": source, "number": number, "result": "option_mapping_failed"})
        if verified_original and answer:
            trusted = q.setdefault("_verified_answers", {})
            identity = question_bank.answer_identity(answer, kind)
            evidence = trusted.setdefault(identity, {"answer": answer, "source": source})
            for field in ("solution_steps", "knowledge_points"):
                if not evidence.get(field) and candidate.get(field):
                    evidence[field] = candidate[field]
            if len(trusted) > 1 and not q.get("_verified_public_conflict"):
                q["_verified_public_conflict"] = True
                events.append({"source": source, "number": number, "result": "shared_answer_conflict",
                               "sources": sorted({entry["source"] for entry in trusted.values()})})
        compatible_reference = not (answer_conflict and q.get("published_answer")
                                     and question_bank.answer_identity(answer, kind) !=
                                     question_bank.answer_identity(q["published_answer"], kind))
        if (compatible_reference and not q.get("reference_solution_steps") and not stored_solution_steps(getattr(saved, "solution_steps", None))
                and candidate.get("solution_steps")):
            q["reference_solution_steps"] = candidate["solution_steps"]
            changed.append("solution_steps")
        if compatible_reference and not q.get("reference_knowledge_points") and candidate.get("knowledge_points"):
            q["reference_knowledge_points"] = candidate["knowledge_points"]
            changed.append("knowledge_points")
        if compatible_reference and not q.get("scoring_reference") and candidate.get("scoring_reference"):
            q["scoring_reference"] = candidate["scoring_reference"]
            changed.append("scoring_reference")
        if (printed_review and not continuation and (verified_material or restored_material)
                and (q["type"] not in CHOICE_TYPES or bool(answer) or not q.get("student_answer"))):
            q["ocr_diagnostic"] = q.get("ocr_diagnostic") or q.get("review_reason")
            q["review_reason"] = None
            q["printed_material_unconfirmed"] = False
            changed.append("printed_review_resolved")
        if changed:
            if "content" in changed:
                q["reference_source"] = source
            else:
                q.setdefault("reference_source", source)
        events.append({"source": source, "number": number, "result": "filled" if changed else "no_new_fields",
                       "fields": changed, **({"evidence_urls": candidate["source_urls"]}
                                               if changed and candidate.get("source_urls") else {})})


    if display_only or not recover_missing or not same_edition:
        return
    by_number = {str(q["number"]): q for q in questions}
    for number, candidate in candidates.items():
        old = by_number.get(number)
        if old and (old.get("content") or old.get("crop_path")
                    or (old.get("handwriting_status") not in (None, "blank"))):
            continue
        try:
            score = Decimal(str(candidate.get("score")))
        except InvalidOperation:
            score = None
        stem, options = _stem(candidate)
        kind = candidate.get("type")
        if (not re.fullmatch(r"[1-9]\d{0,2}", number) or not stem or not kind
                or candidate.get("electronic_original") and not candidate.get("material_complete")
                or score is None and not (verified_paper or candidate.get("electronic_original"))
                or score is not None and (not score.is_finite() or score <= 0)
                or kind in CHOICE_TYPES and (len(options) < 2 or not all(option.get("text") for option in options))):
            events.append({"source": source, "number": number, "result": "missing_question_reference_incomplete"})
            continue
        material = {
            "number": number, "content": stem, "options": options, "type": kind, "score": score,
            "published_answer": candidate.get("standard_answer"),
            "_verified_reference_identity": bool(verified_paper or (
                candidate.get("electronic_original") and candidate.get("material_complete"))),
            "scoring_reference": candidate.get("scoring_reference"),
            "reference_solution_steps": candidate.get("solution_steps") or [],
            "reference_knowledge_points": candidate.get("knowledge_points") or [],
            "figure_description": candidate.get("figure_description"),
            "use_figure_description": bool(candidate.get("figure_description")),
            "restored_from_reference": True, "reference_source": source,
        }
        _set_original_display(material, candidate, source)
        if material["_verified_reference_identity"] and material["published_answer"]:
            answer = material["published_answer"]
            material["_verified_answers"] = {question_bank.answer_identity(answer, kind): {
                "answer": answer, "source": source, "solution_steps": material["reference_solution_steps"],
                "knowledge_points": material["reference_knowledge_points"],
            }}
        if old is None:
            questions.append({"global_id": f"reference_q{number}", **material})
        else:
            old.update(material, review_reason=None)
        events.append({"source": source, "number": number, "result": "missing_question_restored",
                       "fields": [field for field, value in material.items() if value is not None and value != []]})


def complete_references(questions, subject, title, matches, practice_id, *, recover_missing=False,
                        paper_hash=None, read_heading=None, upload_ip=None, printed_total_matched=False,
                        use_shared_bank=False, declared_total=None, read_login_region=None):
    """Audit each bounded lookup while preserving authoritative local keys and student evidence.

    补全入口：按固定优先级依次尝试本地目录、内置校验参考、共享题库与本地试卷索引、
    授权归档、公开页面与学科网候选版本，每步只补"仍缺"的印刷材料。

    Args:
        questions: 题目列表（原地补全）。
        subject: 学科编码。
        title: 上传时的试卷标题（可被页面识别出的标题覆盖）。
        matches: 题库复用匹配结果（题号 → 匹配对象）。
        practice_id: 批次/练习编号，仅用于日志关联。
        recover_missing: 是否允许补回完全缺失的题。
        paper_hash: 整卷指纹，用于确认"同版"。
        read_heading: 读取卷面标题的回调（无则跳过）。
        upload_ip: 上传端 IP，用于推断地区（只用于选公开来源）。
        printed_total_matched: 印刷分值合计已匹配时不再补回缺题。
        use_shared_bank: 是否允许读写共享题库/本地试卷索引。
        declared_total: 上传时声明的总分。
        read_login_region: 读取最近登录地区的回调（可选）。

    Returns:
        events 列表（每条来源判定一个字典，最后追加 finished 汇总项）。

    副作用：原地修改 questions；可能发起外部网络请求、读写本地索引库；
    全部事件在方法末尾一次性写入日志（含 practice_id 与汇总耗时），
    单条来源失败只记录事件或一条 warning，不向上抛异常。
    """
    started = time.monotonic()
    events = []
    logger.info("试卷补全开始 practice_id=%s 题目数=%d 学科=%s recover_missing=%s",
                practice_id, len(questions), subject, recover_missing)
    public_subject = subject_key(subject)
    prefer_original = public_subject in ("Chemistry", "Physics")
    for index, q in enumerate(questions):
        source = matches.get(index)
        events.append({"source": "local_bank", "number": str(q["number"]),
                       "result": "published_key" if q.get("published_answer") else "matched" if source else "miss",
                       **({"question_id": str(source.id)} if source else {})})

    shared = {}
    fragment_matches = {}

    def shared_reference(question):
        if question.get("_verified_public_conflict"):
            return None, {}
        fingerprint = question_bank.question_hash(question, subject)
        entry = shared.get(fingerprint) or fragment_matches.get(fingerprint)
        if not entry:
            return None, {}
        answer = entry["standard_answer"]
        current = question.get("published_answer")
        kind = question["type"]
        if current and question_bank.answer_identity(current, kind) != question_bank.answer_identity(answer, kind):
            return None, {}
        return answer, (entry if fingerprint in fragment_matches and fingerprint not in shared
                        else question_bank.reference_details(entry["knowledge_points"]))

    def pending():
        unresolved = []
        for index, q in enumerate(questions):
            shared_answer, details = shared_reference(q)
            saved = matches.get(index)
            if (incomplete_subquestions(q.get("content"))
                    or not (q.get("published_answer") or shared_answer or getattr(saved, "answer", None))
                    or not (q.get("reference_solution_steps") or details.get("solution_steps")
                            or stored_solution_steps(getattr(saved, "solution_steps", None)))
                    or printed_material_pending(q)
                    or (not q.get("student_answer") and q.get("handwriting_status") != "blank"
                        and not q.get("original_display_content"))
                    or (q.get("table_expected") or q.get("use_figure_description")) and not q.get("figure_description")):
                unresolved.append(index)
        return unresolved

    catalog = os.getenv("OCR_REFERENCE_CATALOG")
    if catalog and (pending() or recover_missing):
        try:
            papers = json.loads(Path(catalog).read_text(encoding="utf-8"))
            for paper in papers:
                if canonical_subject(paper["subject"]) == canonical_subject(subject):
                    verified = bool(paper_hash and paper_hash in paper.get("paper_fingerprints", []))
                    indices = range(len(questions)) if verified else pending()
                    _apply(questions, indices, f"local:{paper['id']}", paper["questions"], events, local=True,
                           matches=matches, recover_missing=recover_missing, verified_paper=verified)
        except (OSError, ValueError, TypeError, KeyError, AttributeError) as error:
            events.append({"source": "local_catalog", "result": type(error).__name__})
    elif pending():
        events.append({"source": "local_catalog", "result": "not_configured"})

    for paper in (BUILTIN_REFERENCE, BUILTIN_LOCAL_REFERENCE):
        if paper_hash and paper_hash in paper["paper_fingerprints"]:
            verified = {number: dict(question, verified_transcription=True)
                        for number, question in paper["questions"].items()}
            source = paper["paper_url"] if "paper_url" in paper else f"local:{paper['id']}"
            _apply(questions, range(len(questions)), source, verified, events, local=True, matches=matches,
                   recover_missing=recover_missing, verified_paper=True)

    if use_shared_bank:
        try:
            shared = question_bank.find_shared_answers(questions, subject)
        except Exception as error:
            logger.warning("读取共享题库失败，继续正常批改：%s", type(error).__name__)

    # Scores came from print, and contiguous original numbers account for the declared total.
    recover_missing = recover_missing and not printed_total_matched
    def missing_questions_pending():
        if not recover_missing:
            return False
        # After original-paper recovery, recheck coverage if the upload declared a total.
        numbers = [str(q["number"]) for q in questions]
        scores = [q.get("score") for q in questions]
        return not (declared_total is not None and any(q.get("restored_from_reference") for q in questions)
                    and all(number.isdecimal() for number in numbers)
                    and sorted(map(int, numbers)) == list(range(1, len(questions) + 1))
                    and not any(q.get("number_adjusted") for q in questions)
                    and all(score is not None and score > 0 for score in scores)
                    and sum(scores) == declared_total)

    def needs_grading_reference():
        return bool(pending()) or missing_questions_pending()

    def needs_reference():
        return needs_grading_reference() or (prefer_original and any(
            not q.get("original_display_content") for q in questions))

    from app.db.database import SessionLocal

    identified = paper_title(title or "")
    web_enabled = os.getenv("OCR_PUBLIC_REFERENCE_ENABLED", "").lower() == "true"
    local_papers_exist = False
    if use_shared_bank and not web_enabled and needs_reference():
        try:
            with SessionLocal() as index_db:
                local_papers_exist = bool(index_db.execute(text("""
                    SELECT 1 FROM t_printed_paper_reference WHERE subject=:subject LIMIT 1
                """), {"subject": canonical_subject(subject)}).scalar())
        except SQLAlchemyError:
            pass
    if (web_enabled or local_papers_exist) and needs_reference() and read_heading is not None:
        try:
            heading = read_heading()
            if heading:
                identified = heading
            events.append({"source": "paper_heading", "result": "recognized" if heading else "upload_title_fallback",
                           "title": identified})
        except (OSError, ValueError, RuntimeError, TypeError, requests.RequestException) as error:
            events.append({"source": "paper_heading", "result": type(error).__name__})

    if use_shared_bank and needs_reference():
        try:
            with SessionLocal() as index_db:
                candidates = read_paper_candidates(index_db, subject, identified, questions)
                matching = [(edition, material) for edition, material in candidates
                            if _indexed_edition_matches(questions, material)]
                events.append({"source": "local_paper_index", "result": (
                    "verified" if len(matching) == 1 else "ambiguous" if matching else "miss"),
                    "candidates": len(candidates), "verified": len(matching)})
                if len(matching) == 1:
                    edition, material = matching[0]
                    events.append({"source": "local_paper_index", "result": "edition_matched", "edition_hash": edition})
                    _apply(questions, range(len(questions)), f"local:edition-{edition}", material, events,
                           local=True, matches=matches, recover_missing=missing_questions_pending())
                for q in questions:
                    fingerprint = question_bank.question_hash(q, subject)
                    if fingerprint in shared or q.get("published_answer"):
                        continue
                    result, count = find_question_fragments(index_db, q, subject, verify=bool(fingerprint))
                    if result:
                        fragment_matches[fingerprint] = result
                    if count:
                        events.append({"source": "shared_question_fragment", "number": str(q["number"]),
                                       "result": "verified" if result else "candidates_unverified",
                                       "candidates": count})
        except SQLAlchemyError as error:
            events.append({"source": "local_reference_index", "result": "not_deployed" if missing_index(error)
                           else type(error).__name__})

    # Previously downloaded originals remain available even when the vendor
    # search or the logged-in browser session is down.
    archive_dir = os.getenv("OCR_ZXXK_AUTHORIZED_ARCHIVE")
    checked_archives = set()
    if archive_dir and needs_reference():
        archive = Path(archive_dir).expanduser().resolve()
        if archive.is_dir():
            from itertools import islice

            resource_ids = (entry.name for entry in archive.iterdir()
                            if entry.is_dir() and re.fullmatch(r"\d{1,16}", entry.name))
            for resource_id in islice(resource_ids, 30):
                source = f"https://www.zxxk.com/soft/{resource_id}.html"
                checked_archives.add(source)
                try:
                    material, outcome = _read_zxxk_archive(source, archive)
                except OSError as error:
                    material, outcome = {}, type(error).__name__
                if material and _indexed_edition_matches(questions, material):
                    events.append({"source": source, "result": "authorized_archive_verified"})
                    _apply(questions, range(len(questions)), source, material, events,
                           local=False, matches=matches, recover_missing=missing_questions_pending())
                    if not needs_reference():
                        break
                else:
                    events.append({"source": source, "result": "authorized_archive_edition_not_verified"
                                   if material else outcome})

    if not needs_reference():
        events.append({"source": "web", "result": "no_missing_fields"})
    elif not web_enabled:
        events.append({"source": "web", "result": "disabled"})
    else:
        region = local_region(identified, upload_ip)
        region_source = "paper_heading" if local_region(identified, None) else "upload_network"
        if not region and read_login_region is not None:
            region = read_login_region()
            region_source = "recent_login"
        events.append({"source": "paper_search_region", "result": "selected", "region": region or None,
                       "basis": region_source if region else None})
        subject_name = SUBJECT_CN_NAME.get(canonical_subject(subject), "")[2:]
        found, discovery = discover_papers(identified, subject_name, region)
        events.extend(discovery)
        known = HIGH_SCHOOL_MATH_PAPERS if canonical_subject(subject) == "SHighSchool_Math" else PUBLIC_PAPERS.get(public_subject, ())
        public_urls = [url for url in dict.fromkeys((*found, *known))
                       if (urlsplit(url).hostname or "").split(".")[-2:] != ["zxxk", "com"]]

        def remember_edition(candidates):
            if not use_shared_bank or not identified:
                return
            fields = ("content", "options", "type", "score", "standard_answer", "solution_steps",
                      "knowledge_points", "scoring_reference", "figure_description",
                      "electronic_original", "material_complete")
            material = {number: {field: candidate[field] for field in fields if field in candidate}
                        for number, candidate in candidates.items()
                        if str(number).isdecimal() and candidate.get("electronic_original")
                        and candidate.get("material_complete")}
            if not _indexed_edition_matches(questions, material):
                return
            try:
                with SessionLocal.begin() as index_db:
                    edition = save_verified_paper(index_db, subject, identified, material)
                events.append({"source": "local_paper_index", "result": "edition_indexed",
                               "edition_hash": edition, "indexed_questions": len(material)})
            except SQLAlchemyError as error:
                events.append({"source": "local_paper_index", "result": "not_deployed" if missing_index(error)
                               else type(error).__name__})

        def use_sources(urls, editions=None):
            original_questions = [dict(question) for question in questions] if editions is not None else None
            for url in urls:
                try:
                    if editions is None:
                        candidates, status = _read_public(url)
                    else:
                        edition = {}
                        candidates, status = _read_public(url, edition=edition)
                        if edition:
                            events.extend(
                                {"source": url, "result": "zxxk_attachment_read_failed",
                                 "attachment": urlsplit(file)._replace(query="", fragment="").geturl(),
                                 "reason": reason}
                                for file, reason in edition.get("failed_attachments", ())
                            )
                            edition["verified"] = len(_paper_anchors(original_questions, candidates or {})) >= 3
                            editions[url] = edition
                            for sibling in edition["related"]:
                                if sibling not in urls and len(urls) < 20:
                                    urls.append(sibling)
                            events.append({"source": url, "result": "zxxk_version_checked",
                                           "verified": edition["verified"], "includes_both": edition["includes_both"],
                                           "attachment_count": edition.get("attachment_count"),
                                           "member_free_label": edition.get("member_free_label"),
                                           "listed_price_cny": str(edition["price"]) if edition["price"] is not None else None})
                    events.append({"source": url, "result": status})
                    if candidates:
                        if status == "electronic_original":
                            remember_edition(candidates)
                        verified_paper = bool(status != "electronic_original"
                                              and paper_hash and url == BUILTIN_REFERENCE["paper_url"]
                                              and paper_hash in BUILTIN_REFERENCE.get("paper_fingerprints", []))
                        if not prefer_original or needs_grading_reference():
                            indices = range(len(questions)) if status == "electronic_original" or verified_paper else pending()
                            _apply(questions, indices, url, candidates, events, local=False, matches=matches,
                                   recover_missing=missing_questions_pending(), verified_paper=verified_paper)
                        if prefer_original:
                            awaiting = [i for i, q in enumerate(questions) if not q.get("original_display_content")]
                            if awaiting:
                                _apply(questions, awaiting, url, candidates, events, local=False,
                                       verified_paper=verified_paper, display_only=True)
                except (requests.RequestException, ValueError, TypeError, AttributeError) as error:
                    events.append({"source": url, "result": reference_http.failure_code(error)})

        use_sources(public_urls)
        if prefer_original:
            remaining = [q for q in questions if not q.get("original_display_content") and q.get("content")]
            phrases = [max(re.findall(r"[\u4e00-\u9fff]{8,32}", _stem(q)[0]), key=len, default="")
                       for q in remaining]
            for url in discover_question_pages([phrase for phrase in phrases if phrase], subject_name):
                if url in public_urls:
                    continue
                try:
                    candidates, status = _read_public(url)
                    events.append({"source": url, "result": "question_display_" + status})
                    for q in remaining:
                        stem, options = _stem(q)
                        for candidate in (candidates or {}).values():
                            candidate_stem, candidate_options = _stem(candidate)
                            if (_stem_text(stem) == _stem_text(candidate_stem)
                                    and option_map(options) == option_map(candidate_options)):
                                _set_original_display(q, candidate, url)
                                break
                except (requests.RequestException, ValueError, TypeError, AttributeError) as error:
                    events.append({"source": url, "result": reference_http.failure_code(error)})
        if needs_reference():
            candidates, outcome = discover_zxxk_papers(identified, subject_name)
            events.append({"source": "zxxk_fallback", "result": outcome, "candidates": candidates})
            urls = list(dict.fromkeys(filter(None, (edition_url("", url) for url in candidates))))
            editions = {}
            use_sources(urls, editions)
            if urls and needs_reference() and archive_dir:
                archive = Path(archive_dir).expanduser().resolve()
                for url in urls:
                    if url in checked_archives:
                        continue
                    archived, status = _read_zxxk_archive(url, archive)
                    events.append({"source": url, "result": status})
                    if archived:
                        remember_edition(archived)
                        _apply(questions, range(len(questions)), url, archived, events, local=False, matches=matches,
                               recover_missing=missing_questions_pending(), display_only=prefer_original and not needs_grading_reference())
                    if not needs_reference():
                        break
            if urls and needs_reference():
                selected = cheapest_edition(editions)
                if selected:
                    url, edition = selected
                    events.append({"source": url, "result": "zxxk_version_selected",
                                   "listed_price_cny": str(edition["price"]),
                                   "checkout_verified": False})
                else:
                    events.append({"source": "zxxk_fallback", "result": "no_verified_priced_version"})
                events.append({"source": "zxxk_fallback", "result": "member_download_not_connected"})
        else:
            events.append({"source": "zxxk_fallback", "result": "skipped_public_or_local_complete"})

    for q in questions:
        answer, details = shared_reference(q)
        if not answer:
            continue
        fields = []
        if not q.get("published_answer"):
            q["published_answer"] = answer
            q.setdefault("reference_source", "shared_question_bank")
            fields.append("standard_answer")
        for field in ("solution_steps", "knowledge_points"):
            target = "reference_" + field
            if not q.get(target) and details.get(field):
                q[target] = details[field]
                fields.append(target)
        if fields:
            events.append({"source": "shared_question_bank", "number": str(q["number"]),
                           "result": "filled", "fields": fields})

    events.append({"source": "reference_completion", "result": "finished",
                   "missing_questions_unverified": missing_questions_pending(),
                   "remaining_numbers": [str(questions[index]["number"]) for index in pending()],
                   "elapsed_ms": round((time.monotonic() - started) * 1000)})
    logger.info("试卷补全结束 practice_id=%s 事件数=%d 仍缺印刷材料=%d 耗时=%dms", practice_id,
                len(events), len(pending()), round((time.monotonic() - started) * 1000))
    for event in events:
        logger.info("试卷补全 practice_id=%s %s", practice_id, json.dumps(event, ensure_ascii=False))
    return events
