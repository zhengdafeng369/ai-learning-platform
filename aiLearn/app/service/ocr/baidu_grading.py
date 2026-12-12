"""Baidu cut regions and asynchronous Smart Homework Grading."""
import math
from collections import Counter
from difflib import SequenceMatcher
import re
import threading
import time

import cv2
import numpy as np
import requests
from app.core.http_audit import audited_http

from app.core.logger import logger
from app.service.ocr import image_crops
from app.service.ocr.provider_diagnostics import baidu_failure, network_reason, record_failure

from app.service.ocr.baidu_ocr import (
    _BASE, access_token, analyze, invalidate_access_token, location_center, parse_paper, prepare_image, request_ocr,
)
from app.service.ocr.aliyun_vision.parser import detect_question_type
from app.service.ocr.exact_math import (even_quadratic_solution, parabola_equilateral_choices,
                                       second_quadrant_double_angle_solution, rhombic_frustum_solution,
                                       verify_numeric_fill)
from app.service.ocr.scoring import assign_printed_scores, section_scores
from app.service.ocr.choice_answers import CHOICE_TYPES, compare_choice, option_map, selected_contents

_TITLE = re.compile(r"^\s*(?:\$\$\s*)?([1-9]\d{0,2})\s*[.．、](?!\d)\s*")
_UNCERTAIN = re.compile(r"从宽|无法(?:判断|确定|核实)|题干缺失|题干未给出|无题干|看不清|无法辨认")
_LABELS = r"([A-H](?:\s*[,，、]?\s*[A-H]){0,7})(?![A-Za-z])"
_OBSERVED = re.compile(r"(?:作答(?:为|是)|用户选择|用户作答为)\s*(?:选项|选择)?\s*" + _LABELS)
_KEY = re.compile(r"(?:正确(?:选项|答案)(?:为|是|[:：])|对应选项(?:为|是)?)\s*" + _LABELS)
_OPTION_LINE = re.compile(r"^\s*([A-H])\s*(?:[.．、:：)]\s*|\s+)(\S.*)$")
_locks = {(service, op): threading.Lock() for service in ("correct_edu", "paper_cut_edu_vlm")
          for op in ("create_task", "get_result")}
_last_request = {}


def _request(operation, payload, collector, *, service="correct_edu"):
    endpoint = (service, operation)
    api = f"{service}/{operation}"
    for attempt in range(2):
        stage = "ocr_api_unknown"
        response = None
        try:
            token = access_token()
            with _locks[endpoint]:
                remaining = .51 - (time.monotonic() - _last_request.get(endpoint, 0))
                if remaining > 0:
                    time.sleep(remaining)
                _last_request[endpoint] = time.monotonic()
                response = audited_http("baidu_grading", requests.post, f"{_BASE}/rest/2.0/ocr/v1/{service}/{operation}",
                                         params={"access_token": token}, json=payload, timeout=(5, 20))
            if operation == "get_result" and response.status_code == 429:
                stage = "ocr_api_rejected"
                try:
                    detail = response.json()
                except ValueError:
                    detail = None
                if isinstance(detail, dict) and detail.get("error_code"):
                    baidu_failure(api, response, detail)
                else:
                    record_failure("百度", api, status=429, reason="结果查询限流，继续轮询")
                return {"status": "Pending"}
            data = response.json()
            if not isinstance(data, dict):
                raise ValueError("百度异步接口响应结构无效")
            code = str(data.get("error_code") or "0")
            log_id = str(data.get("log_id") or "")
            if log_id.isdecimal():
                logger.info("百度 %s/%s log_id=%s", service, operation, log_id)
            if code in ("110", "111") and attempt == 0:
                stage = "ocr_api_rejected"
                baidu_failure(api, response, data)
                invalidate_access_token(token)
                continue
            if operation == "get_result" and code == "18":
                stage = "ocr_api_rejected"
                baidu_failure(api, response, data)
                return {"status": "Pending"}
            accepted = ("0", "50", "60") if operation == "get_result" else ("0",)
            if not response.ok or code not in accepted:
                stage = "ocr_api_rejected"
                raise RuntimeError(baidu_failure(api, response, data))
            result = data.get("result")
            if result is None and code in ("50", "60"):
                result = {"status": "Pending" if code == "50" else "Running"}
            if not isinstance(result, dict):
                raise ValueError("百度异步接口未返回有效 result")
            stage = "ocr_api"
            if result.get("status") == "Failed":
                record_failure("百度", api, status=response.status_code, code=result.get("error_code") or "Failed",
                               reason=result.get("error_msg") or result.get("message") or "百度异步任务失败",
                               request_id=log_id)
            return result
        except (requests.RequestException, ValueError) as error:
            raise RuntimeError(record_failure("百度", api, status=getattr(response, "status_code", None),
                                              reason=network_reason(error))) from None
        finally:
            if collector is not None:
                collector.add(stage, f"ocr:baidu:{service}/{operation}")


def correct_page(image, collector):
    payload = {"image": prepare_image(image, "correct_edu"), "disable_preprocess": True}
    task_id = _request("create_task", payload, collector).get("task_id")
    if not isinstance(task_id, str) or not task_id:
        raise RuntimeError("百度智能作业批改未返回任务编号")
    deadline = time.monotonic() + 120
    while time.monotonic() < deadline:
        time.sleep(5)
        result = _request("get_result", {"task_id": task_id}, collector)
        if result.get("status") == "Failed":
            raise RuntimeError("百度智能作业批改任务失败")
        if result.get("isAllFinished") is True and result.get("status") == "Success":
            images = result.get("imageResults") or []
            if len(images) != 1:
                raise RuntimeError("百度智能作业批改结果图片数量异常")
            return images[0]
    raise RuntimeError("百度智能作业批改结果查询超时")


def _multimodal_cut(image, collector):
    endpoint = "paper_cut_edu_vlm"
    payload = {"image": prepare_image(image, endpoint), "direction": False, "enhance": False}
    task_id = _request("create_task", payload, collector, service=endpoint).get("task_id")
    if not isinstance(task_id, str) or not task_id:
        raise RuntimeError("百度多模态切题未返回任务编号")
    deadline = time.monotonic() + 120
    while time.monotonic() < deadline:
        time.sleep(5)
        result = _request("get_result", {"task_id": task_id}, collector, service=endpoint)
        if result.get("status") == "Success":
            return result.get("qus_result") or []
        if result.get("status") == "Failed":
            break
    raise RuntimeError("百度多模态切题任务未完成")


def _bounds(points):
    xs, ys = [p["x"] for p in points], [p["y"] for p in points]
    return min(xs), min(ys), max(xs), max(ys)


def _provider_rect(row, ratio):
    areas = row.get("questionArea") or []
    if len(areas) != 1:
        return None
    item = areas[0]
    try:
        return tuple(float(item[k]) / ratio for k in ("left_x", "left_y", "right_x", "right_y"))
    except (KeyError, TypeError, ValueError, ZeroDivisionError):
        return None


def _overlaps(left, right):
    a, b, c, d = left
    x, y, u, v = right
    overlap = max(0, min(c, u) - max(a, x)) * max(0, min(d, v) - max(b, y))
    return overlap > 0 and overlap >= .50 * max((c - a) * (d - b), (u - x) * (v - y))


def _verdict(row, question):
    status = {1: "correct", 2: "wrong", 3: "blank"}.get(row.get("correctResult"))
    reasons = list(dict.fromkeys(str(slot["reason"]).strip() for slot in row.get("slot") or [] if slot.get("reason")))
    explanation = "\n".join(reasons)
    pending = {"grade_status": "ungraded", "error_reason": "百度批改未提供可确认的判分依据",
               "feedback": explanation, "grading_source": "baidu_api"}
    if row.get("isFinish") is not True or row.get("isBlurry") or not status or _UNCERTAIN.search(explanation):
        return pending
    keys = {re.sub(r"[^A-H]", "", mark) for mark in _KEY.findall(explanation)}
    options = question.get("options") or []
    multiple = question.get("type") == "多选题"
    observed = {re.sub(r"[^A-H]", "", mark) for mark in _OBSERVED.findall(explanation)}
    if len(observed) == 1 and question.get("type") in CHOICE_TYPES:
        mark = next(iter(observed))
        if selected_contents(mark, options, multiple):
            if question.get("handwriting_text") and question["handwriting_text"] != mark:
                return {**pending, "error_reason": "百度切题与批改读取的作答不同"}
            question["handwriting_text"] = mark
            if status == "correct" and not keys:
                keys.add(mark)
    key = next(iter(keys)) if len(keys) == 1 else ""
    if key and not selected_contents(key, options, multiple):
        key = ""
    if key and question.get("handwriting_text") and compare_choice(
            question["handwriting_text"], key, options, multiple) != status:
        return {**pending, "error_reason": "百度批改与卷面作答、参考选项冲突"}
    if status == "wrong" and (question.get("type") not in CHOICE_TYPES or multiple):
        return {**pending, "standard_answer": key, "error_reason": "百度判错但未返回可确认的部分分"}
    steps = reasons if status == "correct" and re.search(r"代入|解得|可得|化简|所以|因此", explanation) else []
    if status == "correct" and question.get("type") not in CHOICE_TYPES:
        slots = row.get("slot") or []
        subquestions = set(re.findall(r"[（(]([1-9])[）)]", question.get("content") or ""))
        if (len(subquestions) > 1 and len(slots) < len(subquestions)
                or any(slot.get("correctResult") != 1 for slot in slots)):
            return {**pending, "error_reason": "百度未确认所有小问及部分分"}
    return {"grade_status": status, "standard_answer": key, "grading_source": "baidu_api", "solution_steps": steps,
            "error_reason": explanation if status == "wrong" else "",
            "feedback": explanation}


def verified_provider_grade(row, question):
    observed = question.get("handwriting_text")
    stem, options = question.get("content") or "", question.get("options") or []
    exact = (parabola_equilateral_choices(stem, options) or even_quadratic_solution(stem, options)
             or second_quadrant_double_angle_solution(stem, options) or rhombic_frustum_solution(stem, options))
    result = {**_verdict(row, question), "provider_outcome": row.get("correctResult")}
    if exact and observed:
        multiple = question.get("type") == "多选题" or len(exact["standard_answer"]) > 1
        status = compare_choice(observed, exact["standard_answer"], question["options"], multiple)
        if status == "correct" or status == "wrong" and not multiple:
            question["handwriting_text"] = observed
            points = [{"name": item} if isinstance(item, str) else item for item in exact.get("knowledge_points", [])]
            return {**result, **exact, "knowledge_points": points, "grade_status": status,
                    "error_reason": f"作答 {observed}，验算结果为 {exact['standard_answer']}" if status == "wrong" else "",
                    "feedback": "", "grading_source": "exact_math"}
    return result


_PROVIDER_CONFLICT = "同一原卷作答的百度重跑判定冲突，待复核"


def reconcile_previous_verdict(result, previous_status, previous_reason, previous_answer, answer):
    """Require independent evidence before replacing a contradictory grade on the same answer."""
    if result.get("grading_source") == "exact_math" or not answer or previous_answer != answer:
        return result
    current = {1: "correct", 2: "wrong", 3: "blank"}.get(result.get("provider_outcome"), result.get("grade_status"))
    if previous_status == "ungraded" and (previous_reason or "").startswith("百度判错但"):
        previous_status = "wrong"
    if previous_reason == _PROVIDER_CONFLICT or (
            previous_status in ("correct", "wrong") and current in ("correct", "wrong")
            and previous_status != current):
        return {**result, "grade_status": "ungraded", "error_reason": _PROVIDER_CONFLICT,
                "standard_answer": "", "solution_steps": [], "knowledge_points": []}
    return result


def _scoring(page, width):
    lines = [word for word in page.get("words_result") or []
             if word.get("words") and word.get("location")]
    lines.sort(key=lambda item: item["location"]["top"])
    rules = []
    for index, heading in enumerate(lines):
        x, top = heading["location"]["left"], heading["location"]["top"]
        column = [word for word in lines[index:] if abs(word["location"]["left"] - x) < width * .20]
        tail = [(word["words"], word["location"]["top"]) for word in column]
        anchors = [(int(match[1]), y) for value, y in tail if y > top and (match := _TITLE.match(value))]
        first_top = anchors[0][1] if anchors else float("inf")
        header = [item for item in tail[:8] if item[1] < first_top]
        if header:
            one = section_scores(header, anchors)
            if re.match(r"^[一二三四五六七八九十]+[、.．]", heading["words"]):
                rules.extend(rule for rule in one if rule[0] > 0)
            if re.search(r"满分\s*\d", heading["words"]):
                rules.extend(rule for rule in section_scores(header[:1], anchors) if rule[0] == 0)
    return list(dict.fromkeys(rules))


def _region_lines(words, rectangle):
    left, top, right, bottom = rectangle
    result = []
    for word in words:
        if not word.get("words") or not word.get("location"):
            continue
        x, y = location_center(word["location"])
        if left <= x < right and top <= y < bottom:
            result.append(word)
    return sorted(result, key=lambda word: (word["location"]["top"], word["location"]["left"]))


def _question_from_grade_area(lines, option_words, bounds):
    """Rebuild text only from already located Baidu words inside a Baidu grading area."""
    titles = [(index, m) for index, word in enumerate(lines) if (m := _TITLE.match(word["words"]))]
    if len(titles) != 1:
        return None
    start, title = titles[0]
    readings = []
    label = None
    stem = []
    marks = set()
    for word in lines[start:]:
        value = word["words"].strip()
        if word.get("type") == "handwriting" and re.fullmatch(r"[A-D]{1,4}", value):
            marks.add(value)
            continue
        if word.get("type") == "handwriting":
            suffix = re.search(r"(?<=则)\s*([A-Z]{1,8})\s*$", value)
            if suffix:
                value = value[:suffix.start()].rstrip()
                if set(suffix[1]) <= set("ABCD"):
                    marks.add(suffix[1])
        if match := _OPTION_LINE.match(value):
            label = match[1]
            readings.append((label, match[2], word["location"]["top"]))
        elif label is None:
            stem.append(value)
        else:
            key, content, top = readings[-1]
            readings[-1] = (key, content + " " + value, top)
    counts = Counter(key for key, _, _ in readings)
    if any(count != 1 for count in counts.values()):
        return None
    options = {key: value for key, value, _ in readings}
    cut_options = {}
    for word in _region_lines(option_words, bounds):
        if match := _OPTION_LINE.match(word["words"]):
            cut_options.setdefault(match[1], set()).add(match[2])
    for key, texts in cut_options.items():
        if len(texts) == 1 and (key not in options or options[key].rstrip().endswith(("=", "-", "+"))):
            options[key] = next(iter(texts))
    choices = [{"label": key, "text": value} for key, value in sorted(options.items())]
    choices_complete = set(options) == set("ABCD") and bool(option_map(choices))
    content = _TITLE.sub("", "\n".join(stem), count=1).strip()
    if not content:
        return None
    return {"number": title[1], "original_number": title[1], "type": "选择题",
            "content": content, "options": choices,
            "handwriting_text": next(iter(marks)) if len(marks) == 1 else "", "student_answer": None,
            "choices_complete": choices_complete}


def _question_from_nonchoice_area(lines, row, ratio):
    titles = [(index, m) for index, word in enumerate(lines) if (m := _TITLE.match(word["words"]))]
    if len(titles) != 1:
        return None
    start, title = titles[0]
    slot_boxes = []
    for slot in row.get("slot") or []:
        area = slot.get("handwritingArea")
        if isinstance(area, dict):
            box = _provider_rect({"questionArea": [area]}, ratio)
            if box:
                slot_boxes.append(box)
    words, marks = [], []
    for index, word in enumerate(lines[start:], start=start):
        value = word["words"]
        x, y = location_center(word["location"])
        if index > start and word.get("type") == "handwriting" and any(
                left <= x <= right and top <= y <= bottom for left, top, right, bottom in slot_boxes):
            marks.append(value)
        else:
            words.append(value)
    content = _TITLE.sub("", "\n".join(words), count=1).strip()
    if not content:
        return None
    return {"number": title[1], "original_number": title[1], "type": "填空题" if row.get("type") == 4 else "解答题",
            "content": content, "options": [], "handwriting_text": "\n".join(marks), "student_answer": None}


def _recover_grade_regions(verdicts, candidates, words, cut, width, height, scoring, page_index, ratio=1, reread=None):
    option_words = [{"words": word.get("word"), "location": word.get("word_location")}
                    for block in cut.get("qus_result") or []
                    for element in block.get("qus_element") or [] if str(element.get("elem_type")) == "3"
                    for word in element.get("elem_word") or []]
    proposed = []
    anchors = Counter()
    for rect, row in verdicts:
        if not all(math.isfinite(value) for value in rect):
            continue
        left, top, right, bottom = bounds = (
            math.floor(rect[0]), math.floor(rect[1]), math.ceil(rect[2]), math.ceil(rect[3]))
        if not (0 <= left < right <= width and 0 <= top < bottom <= height):
            continue
        lines = _region_lines(words, bounds)
        numbers = {m[1] for word in lines if (m := _TITLE.match(word["words"]))}
        if not numbers and reread and row.get("type") == 2:
            split_lines = [word for word in words if word.get("location") and _TITLE.match(word["words"])
                           and left <= word["location"]["left"] < right
                           and top <= word["location"]["top"] < top + (bottom - top) / 3
                           and word["location"]["left"] + word["location"]["width"] > right]
            if len(split_lines) == 1:
                lines = reread(bounds)
                numbers = {m[1] for word in lines if (m := _TITLE.match(word["words"]))}
        anchors.update(numbers)
        if row.get("isFinish") is not True:
            continue
        if row.get("type") == 2:
            question = _question_from_grade_area(lines, option_words, bounds)
        elif row.get("type") in (4, 5, 17, 18, 19, 801):
            question = _question_from_nonchoice_area(lines, row, ratio)
        else:
            continue
        if not question:
            continue
        number = question["number"]
        overlapping = [old for old_rect, old in candidates if _overlaps(old_rect, bounds)]
        if any(old["number"] != number for old in overlapping):
            continue
        existing = [old for _, old in candidates if old["number"] == number]
        if len(existing) > 1 or (existing and (not overlapping and question["type"] in CHOICE_TYPES
                or question["type"] in CHOICE_TYPES and len(existing[0].get("options") or []) >= len(question["options"])
                or question["type"] not in CHOICE_TYPES and overlapping)):
            continue
        proposed.append((bounds, row, question))
    for bounds, row, question in proposed:
        number = question["number"]
        if anchors[number] != 1:
            continue
        assign_printed_scores([question], scoring)
        question.update(page_index=page_index, global_id=f"baidu_p{page_index}_q{number}",
                        page_region=bounds, anchor_source="baidu:correct_edu")
        result = verified_provider_grade(row, question)
        if question["type"] in CHOICE_TYPES and result.get("grading_source") != "exact_math":
            if result["grade_status"] in ("correct", "wrong") and (
                    not question["choices_complete"] or not selected_contents(
                        question["handwriting_text"], question["options"], question["type"] == "多选题")):
                result.update(grade_status="ungraded", error_reason="百度批改区域已确认，作答选项仍待核")
            result["solution_steps"] = []
        elif question["type"] not in CHOICE_TYPES and result["grade_status"] != "blank":
            result.update(grade_status="ungraded", error_reason="百度批改区域已确认，作答或判分依据仍待核")
        question["provider_grade"] = result
        yield bounds, question


def _xywh(rect, width, height):
    if not isinstance(rect, list) or len(rect) != 4 or not all(
            isinstance(value, (int, float)) and math.isfinite(value) for value in rect):
        return None
    x, y, w, h = rect
    if 0 <= x < x + w <= width and 0 <= y < y + h <= height:
        return math.floor(x), math.floor(y), math.ceil(x + w), math.ceil(y + h)
    return None


def _inside_region(container, inner):
    return (inner is not None and container[0] <= inner[0] < inner[2] <= container[2]
            and container[1] <= inner[1] < inner[3] <= container[3])


def _vlm_regions(block, width, height):
    """Return whole questions or explicit numbered groups of provider subquestion boxes."""
    bounds = _xywh((block.get("location") or {}).get("qus_location"), width, height)
    if not bounds:
        return
    elements = block.get("qus_elements") or {}
    title = elements.get("qus_words") or ""
    subquestions = elements.get("subQs") or []
    if title:
        yield bounds, title, elements.get("qus_choices") or [], elements.get("qus_ans") or [], subquestions
        return
    # Some double-column results use one parent, with explicit printed
    # question titles and child rectangles for each column.
    groups = []
    for sub in subquestions:
        value = sub.get("subTitle") or ""
        if _TITLE.match(value):
            groups.append([])
        if groups:
            groups[-1].append(sub)
    titles = [_xywh(group[0].get("subQs_location"), width, height) for group in groups]
    for group in groups:
        boxes = [_xywh(sub.get("subQs_location"), width, height) for sub in group]
        if not all(_inside_region(bounds, box) for box in boxes):
            continue
        title_box = boxes[0]
        other_columns = [other for other in titles if other and
                         (other[2] <= title_box[0] or title_box[2] <= other[0])]
        answers = []
        for sub in group:
            for entry in sub.get("ans") or []:
                box = _xywh(entry.get("ans_location"), width, height)
                if not _inside_region(bounds, box):
                    continue
                own_width = min(box[2], title_box[2]) - max(box[0], title_box[0])
                if other_columns and 2 * own_width <= box[2] - box[0]:
                    continue
                answers.append(entry)
                boxes.append(box)
        region = (min(b[0] for b in boxes), min(b[1] for b in boxes),
                  max(b[2] for b in boxes), max(b[3] for b in boxes))
        yield region, group[0]["subTitle"], [], answers, group[1:]


def _vlm_questions(blocks, words, grading_rows, width, height, scoring, page_index, handwriting, reread=None):
    candidates, continuations = [], []
    for block in blocks:
        for bounds, title, choice_data, answer_data, subs in _vlm_regions(block, width, height):
            text = "\n".join([title, *(sub.get("subTitle") or "" for sub in subs)]).strip()
            match = _TITLE.match(title)
            if not match:
                if re.match(r"^\s*[(（]2[)）]", title):
                    continuations.append((bounds, text))
                continue
            number = match[1]
            visible = {m[1] for word in _region_lines(words, bounds)
                       if bounds[0] <= word["location"]["left"] and (m := _TITLE.match(word["words"]))
                       and (word.get("type") != "handwriting" or m[1] == number)}
            if visible - {number}:
                continue
            if number not in visible:
                # Cross-column merged OCR lines may still contain the printed
                # number, anchored by the VLM's explicitly numbered group.
                numbered = re.compile(rf"(?<!\d){number}\s*[.．、]\s*[(（]\s*\d{{1,2}}\s*分")
                merged = [word for word in words if word.get("location")
                          and (numbered.search(word["words"]) or (
                              (mark := _TITLE.match(word["words"])) and mark[1] == number
                              and bounds[0] <= word["location"]["left"] < bounds[2]))
                          and bounds[1] <= location_center(word["location"])[1] < bounds[3]
                          and word["location"]["left"] < bounds[2]
                          and word["location"]["left"] + word["location"]["width"] > bounds[0]]
                if len(merged) != 1:
                    if not reread:
                        continue
                    direct = {m[1] for word in reread(bounds) if (m := _TITLE.match(word["words"]))
                              and (word.get("type") != "handwriting" or m[1] == number)}
                    if direct != {number}:
                        continue
            options = [{"label": entry.get("choices_label", ""), "text": entry.get("choices_text", "")}
                       for entry in choice_data
                       if _inside_region(bounds, _xywh(entry.get("choices_box"), width, height))]
            if choice_data and (len(options) != len(choice_data) or not option_map(options)):
                continue
            content = _TITLE.sub("", text, count=1).strip()
            answers = [entry.get("ans_words") for entry in answer_data
                       if _inside_region(bounds, _xywh(entry.get("ans_location"), width, height))]
            if handwriting and any(not isinstance(value, str) for value in answers):
                continue
            answer = "\n".join(answers).strip() if handwriting else ""
            kind = detect_question_type(content, options, content)
            if options and re.search(r"下列.{0,12}正确的有|多项符合", content):
                kind = "多选题"
            question = dict(number=number, original_number=number, page_index=page_index,
                            global_id=f"baidu_p{page_index}_q{number}", page_region=bounds,
                            anchor_source="baidu:paper_cut_edu_vlm", content=content, options=options,
                            type=kind, student_answer=None,
                            handwriting_text=answer)
            candidates.append(question)
    counts = Counter(q["number"] for q in candidates)
    for question in candidates:
        if counts[question["number"]] != 1:
            continue
        bounds = question["page_region"]
        assign_printed_scores([question], scoring)
        pending = {"grade_status": "ungraded", "error_reason": "百度多模态切题已定位，判分证据仍待核"}
        for other, continuation in continuations:
            if other[0] <= bounds[2] or other[1] >= bounds[1] or not re.search(r"[(（]1[)）]", question["content"]):
                continue
            stem_han, tail_han = (re.sub(r"[^\u4e00-\u9fff]", "", value)
                                  for value in (question["content"], continuation))
            if SequenceMatcher(None, stem_han, tail_han).find_longest_match().size >= 8:
                question["page_regions"] = [bounds, other]
                question["content"] += "\n" + continuation
                pending["error_reason"] = "百度已定位题干与续问，整题判分依据仍待核"
        overlaps = [row for rect, row in grading_rows if _overlaps(bounds, rect)]
        answer = question["handwriting_text"]
        verified_fill = verify_numeric_fill(question["content"], answer) if handwriting and question["type"] == "填空题" else None
        if verified_fill:
            pending = {**verified_fill, "grade_status": "correct", "grading_source": "exact_math",
                       "provider_outcome": overlaps[0].get("correctResult") if len(overlaps) == 1 else None}
        elif len(overlaps) == 1 and "page_regions" not in question and handwriting:
            if question["options"] and not selected_contents(answer, question["options"], question["type"] == "多选题"):
                continue
            result = verified_provider_grade(overlaps[0], question)
            if question["options"] or result["grade_status"] == "blank":
                if question["options"] and result["grade_status"] == "correct" and not result.get("standard_answer"):
                    result["standard_answer"] = answer
                pending = result
            elif result.get("error_reason"):
                pending = result
        question["provider_grade"] = pending
        yield question


def _save_provider_crop(image, question, save_crop):
    regions = question.get("page_regions") or [question["page_region"]]
    pixels = [image[top:bottom, left:right] for left, top, right, bottom in regions]
    if len(pixels) == 1:
        return save_crop(question["number"], pixels[0])
    width = max(part.shape[1] for part in pixels)
    padded = [np.pad(part, ((0, 0), (0, width - part.shape[1]), (0, 0)), constant_values=255)
              for part in pixels]
    return save_crop(question["number"], np.concatenate(padded))


def recognize_baidu_page(image, handwriting, collector, service, save_crop, page_index, *, grade=False):
    encoded = service._encode_crop_to_png_bytes(image)
    page = analyze(encoded, collector, layout=True, detect_direction=True)
    rotations = {1: cv2.ROTATE_90_CLOCKWISE, 2: cv2.ROTATE_180, 3: cv2.ROTATE_90_COUNTERCLOCKWISE}
    cut_params = {"splice_text": "true", "words_type": "handprint_mix", "detect_direction": "true", "enhance": "false"}
    direction = page.get("img_direction", page.get("direction"))
    cut = None
    if direction not in rotations:
        cut = request_ocr("paper_cut_edu", encoded, collector, **cut_params)
        direction = cut.get("direction", direction)
    logger.info("百度整页朝向 page=%s direction=%s size=%sx%s", page_index + 1, direction,
                image.shape[1], image.shape[0])
    if direction in rotations:
        image = cv2.rotate(image, rotations[direction])
        encoded = service._encode_crop_to_png_bytes(image)
        page = analyze(encoded, collector, layout=True)
        cut = request_ocr("paper_cut_edu", encoded, collector, **cut_params)
    if cut.get("direction") not in (None, 0, -1):
        raise ValueError("百度切题和整页识别的朝向不一致")
    if not cut.get("qus_result") and not (handwriting and grade):
        raise ValueError("百度切题未返回任何区域")
    provider = {}
    if handwriting and grade:
        ok, jpeg = cv2.imencode(".jpg", image, [cv2.IMWRITE_JPEG_QUALITY, 92])
        if not ok:
            raise ValueError("无法编码百度批改原图")
        provider = correct_page(jpeg.tobytes(), collector)
    ratio = provider.get("resize_ratio") or 1
    try:
        ratio = float(ratio)
    except (TypeError, ValueError):
        raise ValueError("百度批改图像缩放比例无效") from None
    if not ratio > 0:
        raise ValueError("百度批改图像缩放比例无效")
    verdicts = [(box, row) for row in provider.get("result") or []
                if (box := _provider_rect(row, ratio))]
    height, width = image.shape[:2]
    candidates = []
    words = page.get("words_result") or []
    for block in cut.get("qus_result") or []:
        location = block.get("qus_location")
        points = location.get("points") if isinstance(location, dict) else location
        if not points:
            continue
        try:
            left, top, right, bottom = bounds = _bounds(points)
        except (TypeError, KeyError, ValueError):
            continue
        if not (0 <= left < right <= width and 0 <= top < bottom <= height):
            continue
        lines = _region_lines(words, bounds)
        numbers = {match[1] for word in lines if (match := _TITLE.match(word["words"]))}
        if len(numbers) != 1:
            continue
        number = numbers.pop()
        parsed = parse_paper({"qus_result": [block]}, {"words_result": lines})
        question = next((entry for entry in parsed if entry["number"] == number and not entry.get("recovered")), None)
        if question is None:
            title = next(word["words"] for word in lines if _TITLE.match(word["words"]))
            question = {"content": title, "options": [], "type": "未知"}
        text = _TITLE.sub("", question["content"], count=1).strip()
        if not text:
            continue
        question["content"] = text
        question["type"] = detect_question_type(text, question["options"], text)
        if re.search(r"下列.{0,12}正确的有|多项符合", text) and question["options"]:
            question["type"] = "多选题"
        answer = str((block.get("elem_text") or {}).get("answer_text") or "").strip()
        if question["type"] in CHOICE_TYPES:
            mark = re.fullmatch(r"[A-H]{1,8}", answer) or re.search(r"(?<=[=＝为则])\s*([A-H]{1,8})\s*$", answer)
            answer = mark[0].strip() if mark else ""
        question.update(number=number, original_number=number, page_index=page_index,
                        global_id=f"baidu_p{page_index}_q{number}", page_region=bounds,
                        handwriting_text=answer if handwriting else "", anchor_source="baidu:paper_cut_edu",
                        student_answer=None, provider_grade={"grade_status": "ungraded",
                                                            "error_reason": "百度切题与批改区域未能唯一对齐"})
        candidates.append((bounds, question))

    scoring = _scoring(page, width)
    assign_printed_scores([question for _, question in candidates], scoring)
    questions = []
    for bounds, question in candidates:
        if sum(item["number"] == question["number"] for _, item in candidates) > 1:
            question["review_reason"] = "百度切题返回重复题号"
            questions.append(question)
            continue
        matches = [(box, row) for box, row in verdicts if _overlaps(bounds, box)]
        if len(matches) == 1 and sum(_overlaps(other, matches[0][0]) for other, _ in candidates) == 1:
            row = matches[0][1]
            if row.get("type") in (5, 17, 18, 19, 801):
                question["type"] = "解答题"
            elif row.get("type") == 2 and question["type"] not in CHOICE_TYPES:
                question["type"] = "选择题"
            question["provider_grade"] = verified_provider_grade(row, question)
        left, top, right, bottom = bounds
        question["crop_path"] = save_crop(question["number"], image[top:bottom, left:right])
        questions.append(question)
    def reread(bounds):
        left, top, right, bottom = bounds
        try:
            result = analyze(service._encode_crop_to_png_bytes(image[top:bottom, left:right]), collector, layout=True)
        except (RuntimeError, ValueError):
            return []
        return _region_lines(
            [{**word, "location": {**word["location"], "left": left + word["location"]["left"],
                                  "top": top + word["location"]["top"]}}
             for word in result.get("words_result") or [] if word.get("location")], bounds,
        )

    for bounds, question in _recover_grade_regions(verdicts, candidates, words, cut, width, height, scoring,
                                                    page_index, ratio, reread):
        questions = [old for old in questions if old["number"] != question["number"]]
        left, top, right, bottom = bounds
        question["crop_path"] = save_crop(question["number"], image[top:bottom, left:right])
        questions.append(question)
    printed = {m[1] for word in words if (m := _TITLE.match(word.get("words") or ""))}
    emitted = {q["number"] for q in questions}
    if grade and handwriting and (printed - emitted or any(
            q.get("provider_grade", {}).get("grade_status") == "ungraded"
            or q["type"] in CHOICE_TYPES and (not option_map(q["options"]) or not q.get("handwriting_text"))
            for q in questions)):
        try:
            vlm = _multimodal_cut(jpeg.tobytes(), collector)
            for question in _vlm_questions(vlm, words, verdicts, width, height, scoring, page_index, handwriting, reread):
                current = next((q for q in questions if q["number"] == question["number"]), None)
                result = question["provider_grade"]
                if current and result.get("grading_source") != "exact_math":
                    old = current.get("provider_grade") or {}
                    if old.get("grade_status") != "ungraded":
                        richer = (result["grade_status"] == old.get("grade_status")
                                  and question["type"] in CHOICE_TYPES and option_map(question["options"])
                                  and (not option_map(current["options"]) or not current.get("handwriting_text")))
                        if not richer:
                            continue
                    if result["grade_status"] == "ungraded" and current.get("anchor_source") != "baidu:correct_edu":
                        continue
                question["crop_path"] = _save_provider_crop(image, question, save_crop)
                questions = [q for q in questions if q["number"] != question["number"]]
                questions.append(question)
        except (RuntimeError, ValueError) as error:
            logger.warning("百度多模态切题补位失败 page=%s error=%s", page_index + 1, error)
    emitted = {q["number"] for q in questions}
    for number in sorted({match[1] for word in page.get("words_result") or []
                          if (match := _TITLE.match(word.get("words") or ""))} - emitted, key=int):
        questions.append(dict(number=number, original_number=number, page_index=page_index,
                              content="", options=[], type="未知", handwriting_text="",
                              global_id=f"baidu_unlocated_q{number}", review_reason="百度切题未可靠定位该题"))
    logger.info("百度页级识别摘要 page=%d document_lines=%d cut_regions=%d valid_cut_regions=%d "
                "grade_regions=%d final_questions=%d crop_count=%d answer_count=%d",
                page_index + 1, len(words), len(cut.get("qus_result") or []), len(candidates),
                len(verdicts), len(questions), sum(bool(q.get("crop_path")) for q in questions),
                sum(bool(q.get("handwriting_text")) for q in questions))
    return questions, scoring


def recognize_original_question(image, number, handwriting, collector, service, page_index):
    directory = service._make_crop_batch_dir("baidu_question")

    def save(number, pixels):
        path = image_crops.question_crop_path(directory, page_index, number)
        if not service._imwrite_safe(path, pixels):
            raise ValueError("百度切片保存失败")
        return str(path)

    questions, _ = recognize_baidu_page(image, handwriting, collector, service, save, page_index, grade=True)
    matches = [q for q in questions if q["number"] == str(number) and q.get("crop_path")
               and not q.get("review_reason")]
    if len(matches) != 1:
        raise ValueError("百度切题未能可靠定位该题")
    return matches[0]
