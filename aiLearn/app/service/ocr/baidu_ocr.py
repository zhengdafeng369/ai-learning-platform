"""Baidu education OCR adapter for the shared paper and handwriting pipeline."""
from collections import Counter
from io import BytesIO
import base64
import os
import re
import random
import threading
import time

import requests
from app.core.http_audit import audited_http
from PIL import Image, UnidentifiedImageError

from app.core.logger import logger
from app.service.ocr.provider_diagnostics import baidu_failure, network_reason, record_failure

from app.service.ocr.aliyun_vision.parser import parse_structed_subject
from app.service.ocr.scoring import section_scores
from app.service.ocr.question_blocks import choice_handwriting, is_choice

_BASE = "https://aip.baidubce.com"
_token_lock = threading.Lock()
_request_slots = threading.BoundedSemaphore(2)
_token = ""
_token_expires = 0.0


def _credentials():
    api_key = os.getenv("BAIDU_OCR_API_KEY", "").strip()
    secret_key = os.getenv("BAIDU_OCR_SECRET_KEY", "").strip()
    if api_key or secret_key:
        return api_key, secret_key
    # Support deployment environments that have yet to rename the credential pair.
    return os.getenv("BAIDU_API_KEY", "").strip(), os.getenv("BAIDU_SECRET_KEY", "").strip()


def configured():
    return all(_credentials())


def access_token():
    global _token, _token_expires
    with _token_lock:
        if _token and time.monotonic() < _token_expires:
            return _token
        api_key, secret_key = _credentials()
        if not api_key or not secret_key:
            raise RuntimeError(record_failure("百度", "oauth/token", code="missing_credentials", reason="百度 OCR 凭证未配置"))
        response = None
        try:
            response = audited_http("baidu_token", requests.post, f"{_BASE}/oauth/2.0/token", data={
                "grant_type": "client_credentials",
                "client_id": api_key,
                "client_secret": secret_key,
            }, timeout=(5, 15))
            result = response.json()
            if not isinstance(result, dict):
                raise ValueError("invalid_response")
        except (requests.RequestException, ValueError) as error:
            raise RuntimeError(record_failure("百度", "oauth/token", status=getattr(response, "status_code", None),
                                              reason=network_reason(error))) from None
        if not response.ok or not result.get("access_token"):
            raise RuntimeError(baidu_failure("oauth/token", response, result))
        _token = result["access_token"]
        _token_expires = time.monotonic() + max(0, int(result.get("expires_in", 0)) - 60)
        return _token


def _notify_unavailable():
    from app.service.ocr.provider_alerts import notify_provider_issue
    notify_provider_issue("baidu_ocr_unavailable")


def invalidate_access_token(token):
    global _token_expires
    with _token_lock:
        if _token == token:
            _token_expires = 0


def prepare_image(image, endpoint):
    """Return raw base64, using the documented encoded length and pixel limits."""
    minimum = 512 if endpoint == "correct_edu" else 15
    maximum, limit = (4096, 8_000_000) if endpoint == "handwriting" else (8192, 10_000_000)

    def encode(pixels):
        encoded = base64.b64encode(pixels).decode("ascii")
        escaped = sum(encoded.count(symbol) for symbol in "+/=")
        return encoded if len(encoded) + 2 * escaped <= limit else None

    try:
        with Image.open(BytesIO(image)) as picture:
            if picture.format not in ("PNG", "JPEG", "BMP"):
                raise ValueError(f"百度 {endpoint} 不支持此图片格式")
            if min(picture.size) < minimum or max(picture.size) > maximum:
                raise ValueError(f"百度 {endpoint} 图片尺寸不符，短边须至少 {minimum}px，长边不得超过 {maximum}px")
            encoded = encode(image)
            if encoded is not None:
                return encoded
            rgb = picture.convert("RGB")
            for quality in (92, 85, 75, 60, 50):
                output = BytesIO()
                rgb.save(output, format="JPEG", quality=quality)
                encoded = encode(output.getvalue())
                if encoded is not None:
                    return encoded
    except (UnidentifiedImageError, OSError, Image.DecompressionBombError):
        raise ValueError(f"百度 {endpoint} 图片无法读取") from None
    raise ValueError(f"百度 {endpoint} 图片编码后超过大小上限")


def request_ocr(endpoint, image, collector, *, max_attempts=4, read_timeout=40, **params):
    payload = {**params, "image": prepare_image(image, endpoint)}
    for attempt in range(max_attempts):
        try:
            token = access_token()
        except RuntimeError:
            _notify_unavailable()
            raise
        stage = "ocr_api_unknown"
        response = None
        try:
            with _request_slots:
                response = audited_http("baidu_ocr", requests.post, f"{_BASE}/rest/2.0/ocr/v1/{endpoint}",
                                         params={"access_token": token}, data=payload,
                                         timeout=(5, read_timeout))
            result = response.json()
            if not isinstance(result, dict):
                raise ValueError("百度 OCR 响应结构无效")
            code = str(result.get("error_code") or "0")
            log_id = str(result.get("log_id") or "")
            if log_id.isdecimal():
                logger.info("百度 OCR %s log_id=%s", endpoint, log_id)
            stage = "ocr_api_rejected" if code != "0" or not response.ok else "ocr_api"
        except (requests.RequestException, ValueError) as error:
            detail = record_failure("百度", endpoint, status=getattr(response, "status_code", None),
                                    reason=network_reason(error))
            _notify_unavailable()
            raise RuntimeError(detail) from None
        finally:
            if collector is not None:
                collector.add(stage, f"ocr:baidu:{endpoint}")
        if response.ok and code == "0":
            return result
        detail = baidu_failure(endpoint, response, result)
        if code in ("110", "111") and attempt == 0:
            invalidate_access_token(token)
        elif code == "18" or response.status_code == 429:
            if attempt == max_attempts - 1:
                break
            time.sleep(0.6 * (2 ** attempt) + random.uniform(0, 0.3))
        else:
            break
    if code in ("6", "14", "17", "18", "19", "110", "111") or not response.ok:
        _notify_unavailable()
    raise RuntimeError(detail)


def analyze(image, collector, layout=False, words_type="handprint_mix", *, detect_direction=False):
    return request_ocr("doc_analysis", image, collector, words_type=words_type,
                       language_type="CHN_ENG", result_type="big", layout_analysis=str(layout).lower(), recg_formula="true",
                       detect_direction=str(detect_direction).lower())


def location_center(location):
    return (location["left"] + location["width"] / 2,
            location["top"] + location["height"] / 2)


_QUESTION_NUMBER = re.compile(r"^\s*(\d{1,3})\s*[.．、](?!\d)")
_OPTION = re.compile(r"^[.． ]*([A-D])[.．、)）]\s*(.+)")
_CAPTION = re.compile(r"^[（(]\s*第\s*(\d{1,3})\s*题\s*[）)]$")


def line_points(location):
    x, y = location["left"], location["top"]
    return [{"x": x, "y": y}, {"x": x + location["width"], "y": y + location["height"]}]


def parse_paper(cut, page):
    lines = [w for w in page.get("words_result", []) if w.get("words") and w.get("location")]
    questions = []
    for block in cut.get("qus_result", []):
        location = block.get("qus_location")
        points = location.get("points") if isinstance(location, dict) else location
        if not points:
            continue
        top, bottom = min(p["y"] for p in points), max(p["y"] for p in points)
        elements = []
        options = {}
        for element in block.get("qus_element", []):
            kind = str(element.get("elem_type"))
            if kind not in ("0", "3"):
                continue
            words = [w.get("word") for w in element.get("elem_word", []) if w.get("word")]
            printed = " ".join(words).strip()
            option = _OPTION.match(printed)
            if option:
                options[option[1]] = option[2]
            elif kind == "0" and printed:
                elements.append({"text": printed, "type": 0})
        numbered = next((i for i, item in enumerate(elements) if _QUESTION_NUMBER.match(item["text"])), None)
        if numbered is not None:
            elements = elements[numbered:]
        flattened = " ".join(e["text"] for e in elements)
        if not flattened:
            continue
        if options:
            # Stray printed answer brackets sometimes contain a spurious OCR letter.
            elements[-1]["text"] = re.sub(r"\s+[A-H]\s+[)）]\s*$", "", elements[-1]["text"])
            flattened = " ".join(e["text"] for e in elements)
        block_lines = [w for w in lines if top - 3 <= location_center(w["location"])[1] <= bottom + 3]
        if numbered:
            number = _QUESTION_NUMBER.match(elements[0]["text"])[1]
            title = next((w for w in block_lines if
                          (match := _QUESTION_NUMBER.match(w["words"])) and match[1] == number), None)
            if title:
                title_top = title["location"]["top"]
                points = [{**point, "y": max(point["y"], title_top)} for point in points]
        for line in block_lines:
            option = _OPTION.match(line["words"])
            if option and line.get("type") == "print":
                options.setdefault(option[1], option[2])
        elements.extend({"text": f"{key}.{value}", "type": 1} for key, value in sorted(options.items()))
        question = parse_structed_subject({"text": flattened, "pos_list": [points], "element_list": elements})
        if question:
            question["figure_boxes"] = []
            question["_page_choice_slots"] = [element for element in block.get("qus_element", [])
                                               if str(element.get("elem_type")) == "2"]
            questions.append(question)

    # A cut block can merge a section heading with two numbered questions.
    # Recover only explicit, unique line anchors that are absent from the cut.
    anchors = [(match[1], w) for w in lines if (match := _QUESTION_NUMBER.match(w["words"]))]
    counts = Counter(number for number, _ in anchors)
    present = {q["number"] for q in questions}
    for number, line in anchors:
        if number in present or counts[number] != 1 or len(line["words"]) < 12:
            continue
        question = parse_structed_subject({"text": line["words"], "pos_list": [line_points(line["location"])]})
        if question:
            question.update(figure_boxes=[], recovered=True, review_reason="切题漏出，按整页识别补回，待复核")
            questions.append(question)
    questions.sort(key=lambda q: q["y_min"])

    captions = [(match[1], location_center(line["location"]))
                for line in lines if (match := _CAPTION.fullmatch(line["words"].strip()))]
    by_number = {q["number"]: q for q in questions}
    for entry in page.get("layouts", []):
        points = entry.get("layout_location") or []
        if entry.get("layout") not in ("figure", "table") or not points:
            continue
        left, right = min(p["x"] for p in points), max(p["x"] for p in points)
        top, bottom = min(p["y"] for p in points), max(p["y"] for p in points)
        figure_captions = [(abs(y - bottom), number) for number, (x, y) in captions
                           if left <= x <= right and (top + bottom) / 2 <= y <= bottom + 120]
        if figure_captions:
            _, number = min(figure_captions)
            if number in by_number:
                by_number[number]["figure_boxes"].append(points)
                continue
        center = (top + bottom) / 2
        candidates = [q for q in questions if q["y_min"] <= center <= q["y_max"]]
        if len(candidates) == 1:
            candidates[0]["figure_boxes"].append(points)
    for entry in page.get("formula_result", []):
        if not entry.get("form_location") or not entry.get("form_words"):
            continue
        x, y = location_center(entry["form_location"])
        matching = [w for w in lines if contains(w["location"], x, y)]
        if not matching or any(w.get("type") == "handwriting" for w in matching):
            continue
        candidates = [q for q in questions if contains_question(q, x, y)]
        if len(candidates) == 1:
            candidates[0]["formulas"].append(entry["form_words"])
            candidates[0]["has_formula"] = True
            candidates[0]["use_printed_formulas"] = True
    return questions


def page_choice_answers(questions, page, width):
    """Match handwritten choices within the uniquely numbered question's answer area."""
    numbers = Counter(q["number"] for q in questions)
    lines = [line for line in page.get("words_result", [])
             if line.get("type") == "handwriting" and line.get("location")]
    answers = {}
    for question in questions:
        slots = question.get("_page_choice_slots", [])
        number = question["number"]
        if not number.isdecimal() or numbers[number] != 1 or not is_choice(question):
            continue
        allowed = {option["label"] for option in question.get("options", [])} or set("ABCD")
        multiple = question.get("type") == "多选题"

        def valid_answer(value):
            answer = choice_handwriting(value or "")
            if answer and (multiple or len(answer) == 1) and set(answer) <= allowed:
                return answer
            return ""

        structured, positioned = set(), set()
        for slot in slots:
            points = slot.get("elem_location", {}).get("points") or []
            if not points:
                continue
            xs, ys = [p["x"] for p in points], [p["y"] for p in points]
            left, right = min(xs), max(xs)
            top, bottom = min(ys), max(ys)
            if bottom <= top or right <= left:
                continue
            if not question["y_min"] <= (top + bottom) / 2 <= question["y_max"]:
                continue
            for word in slot.get("elem_word", []):
                if word.get("word_type") == "handwriting":
                    structured.add(valid_answer(word.get("word")))
            for line in lines:
                x, y = location_center(line["location"])
                if left <= x <= right and top <= y <= bottom:
                    positioned.add(valid_answer(line.get("words")))
        if not slots:
            # A different cutting provider has no Baidu answer slots. Only
            # accept an isolated letter in the right-hand answer column.
            for line in lines:
                x, y = location_center(line["location"])
                if x >= width * 0.8 and contains_question(question, x, y):
                    owners = [other for other in questions if contains_question(other, x, y)]
                    if len(owners) == 1:
                        positioned.add(valid_answer(line.get("words")))
        candidates = (structured | positioned) - {""}
        if len(candidates) == 1:
            answers[number] = candidates.pop()
    return answers


def supplement_question_anchors(questions, page, width, height):
    """Append missing printed anchors; existing OCR blocks are authoritative."""
    anchors = []
    for row in page.get("words_result", []):
        line, location = (row.get("words") or "").strip(), row.get("location") or {}
        match = re.match(r"^(\d{1,2})\s*[.．、](?:(?!\d)|(?=\d{2,4}年))", line)
        if (not match or len(line) < 9 or not 1 <= int(match[1]) <= 99
                or not 0 <= location.get("left", width) <= width * .18
                or not 0 <= location.get("top", height) < height
                or not location.get("height") or not location.get("width")):
            continue
        anchors.append((match[1], line, location))
    counts = Counter(number for number, _, _ in anchors)
    ordered = sorted((item for item in anchors if counts[item[0]] == 1), key=lambda item: item[2]["top"])
    if any(int(a[0]) >= int(b[0]) for a, b in zip(ordered, ordered[1:])):
        return 0, 0
    existing = {q["number"]: q for q in questions}
    added = confirmed = 0
    for number, line, location in ordered:
        current = existing.get(number)
        if current:
            if current.get("recovered") and current["y_min"] <= location_center(location)[1] <= current["y_max"]:
                current["anchor_source"] = "baidu:accurate_confirmed"
                confirmed += 1
            continue
        block = parse_structed_subject({"text": line, "pos_list": [line_points(location)]})
        if block:
            block.update(number=number, recovered=True, anchor_source="baidu:accurate",
                         review_reason="通用含位置版补回漏题，仅确认题号和首行，待复核")
            questions.append(block)
            added += 1
    if added:
        questions.sort(key=lambda item: item["y_min"])
    return added, confirmed


def cross_check_handwriting(image, question, collector):
    """Cross-check a candidate without converting a single weak OCR read into a grade."""
    from app.service.ocr.scoring import same_fill_answer

    result = request_ocr("handwriting", image, collector)
    lines = [item["words"].strip() for item in result.get("words_result", []) if item.get("words")]
    primary = (question.get("handwriting_text") or "").strip()
    if not primary or len(lines) != 1:
        return "inconclusive"
    candidate = lines[0]
    if is_choice(question):
        allowed = {item["label"] for item in question.get("options", [])} or set("ABCD")
        selected = choice_handwriting(candidate)
        if not selected or not set(selected) <= allowed:
            return "inconclusive"
        return "agree" if set(selected) == set(choice_handwriting(primary)) else "conflict"
    if question.get("type") == "填空题" and re.fullmatch(r"[\w=+*/^().－−×÷ -]+", candidate) and (
            re.search(r"[=+*/^]", candidate) or candidate.isdecimal()):
        return "agree" if same_fill_answer(primary, candidate) else "conflict"
    return "inconclusive"


def choice_mark_crop(image, question):
    """Crop only the unique handwritten mark identified by the cutting API."""
    marks = []
    for slot in question.get("_page_choice_slots", []):
        for word in slot.get("elem_word", []):
            location = word.get("word_location")
            if word.get("word_type") != "handwriting" or not location:
                continue
            _, y = location_center(location)
            if question["y_min"] <= y <= question["y_max"]:
                marks.append(location)
    if len(marks) != 1:
        return None
    location = marks[0]
    x, y = location["left"], location["top"]
    w, h = location["width"], location["height"]
    if min(w, h) <= 0:
        return None
    pad = max(6, round(min(w, h) * 0.2))
    return image[max(0, y-pad):y+h+pad, max(0, x-pad):x+w+pad]


def contains(location, x, y):
    left, top = location["left"], location["top"]
    return left <= x <= left + location["width"] and top <= y <= top + location["height"]


def contains_question(question, x, y):
    p = question["position"]
    return p and contains({"left": p["x"], "top": p["y"], "width": p["width"], "height": p["height"]}, x, y)


class ConfiguredCloudOcr:
    """Select providers per stage and reuse the existing visual and crop logic."""

    def __init__(self, aliyun, settings, split_questions):
        self.aliyun = aliyun
        self.settings = settings
        provider = settings.paper_provider if split_questions else settings.handwriting_provider
        if (provider == "baidu" or settings.figure_mode in ("baidu", "hybrid")
                or settings.handwriting_provider == "baidu") and not configured():
            raise RuntimeError("平台已选择百度 OCR，服务尚未配置百度应用凭证")
        self.ocr_available = configured() if provider == "baidu" else aliyun.ocr_available
        self.vision_available = aliyun.vision_available

    def __getattr__(self, name):
        return getattr(self.aliyun, name)

    def recognize_paper_cut(self, image_bytes, subject, token_collector=None):
        if self.settings.paper_provider == "aliyun":
            return self.aliyun.recognize_paper_cut(image_bytes, subject, token_collector=token_collector,
                                                  vision_fallback=self.settings.vision_fallback)
        cut = request_ocr("paper_cut_edu", image_bytes, token_collector,
                          words_type="handprint_mix", splice_text="true")
        page = analyze(image_bytes, token_collector, layout=True)
        return parse_paper(cut, page), page

    def recover_missing_questions(self, *args, **kwargs):
        return self.aliyun.recover_missing_questions(*args, **kwargs)

    def recognize_handwriting(self, image_bytes, token_collector=None):
        if self.settings.handwriting_provider == "aliyun":
            return self.aliyun.recognize_handwriting(image_bytes, token_collector=token_collector)
        page = analyze(image_bytes, token_collector, words_type="handwring_only")
        lines = [line["words"] for line in page.get("words_result", []) if line.get("words")]
        return {"text": "\n".join(lines), "total_lines": len(lines)}

    def extract_handwriting(self, image_base64, token_collector=None, prompt=None, subject=None):
        if self.settings.handwriting_provider == "aliyun":
            return self.aliyun.extract_handwriting(image_base64, token_collector=token_collector, prompt=prompt, subject=subject)
        return self.recognize_handwriting(decode_image(image_base64), token_collector)["text"]

    def has_handwriting(self, image_base64, token_collector=None):
        # The vision check distinguishes empty from unreadable handwriting.
        if not self.vision_available and self.settings.handwriting_provider == "baidu":
            return True
        return self.aliyun.has_handwriting(image_base64, token_collector=token_collector)

    def describe_figure(self, image_base64, subject_type, token_collector=None, figure_images=None):
        mode = self.settings.figure_mode
        if mode == "off":
            return None
        parts = []
        if mode in ("baidu", "hybrid"):
            for index, image in enumerate(figure_images or [image_base64], 1):
                page = analyze(decode_image(image), token_collector)
                labels = [line["words"] for line in page.get("words_result", []) if line.get("words")]
                if labels:
                    parts.append(f"图 {index} OCR 标注：" + " / ".join(labels))
        if mode in ("aliyun", "hybrid") and self.vision_available:
            description = self.aliyun.describe_figure(image_base64, subject_type, token_collector=token_collector)
            if description:
                parts.append(description)
        return "\n".join(parts) or None


def decode_image(image_base64):
    return base64.b64decode(image_base64.partition(",")[2] if image_base64.startswith("data:") else image_base64)


def printed_scoring(page):
    lines = sorted(((w["words"], w["location"]["top"]) for w in page.get("words_result", [])
                    if w.get("words") and w.get("location") and (
                        w.get("type") == "print" or _QUESTION_NUMBER.match(w["words"]))),
                   key=lambda item: item[1])
    anchors = []
    for line, y in lines:
        match = re.match(r"^(\d{1,3})[.．、](?!\d)", line)
        if match:
            anchors.append((int(match[1]), y))
    return section_scores(lines, anchors)
