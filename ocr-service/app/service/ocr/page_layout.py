"""Bind printed material and handwriting to one region of the original page."""

import re
from collections import Counter

import cv2
import numpy as np

from app.service.ocr.aliyun_vision.parser import _strip_options_from_stem, detect_question_type

_TITLE = re.compile(r"^([1-9]\d{0,2})\s*[.．、]\s*(?!\s*\d(?!\d{3}年))(\S.*)")
_SECTION = re.compile(r"^[一二三四五六七八九十]+\s*[、．.]")
REVIEW = "原卷题号或区域定位冲突，待复核"


def page_gutter(image):
    """Find a sustained central whitespace gutter in the body of the page."""
    height, width = image.shape[:2]
    gray = cv2.cvtColor(image[height // 10:height * 9 // 10], cv2.COLOR_BGR2GRAY)
    ink = np.mean(gray < 150, axis=0)
    left, right = width * 42 // 100, width * 58 // 100
    clear = (ink[left:right] < 0.012).astype(np.int8)
    runs = np.flatnonzero(np.diff(np.r_[0, clear, 0]))
    candidates = []
    for start, end in zip(runs[::2], runs[1::2]):
        if end - start < width * .012:
            continue
        middle = left + (start + end) // 2
        if min(np.median(ink[middle - width // 5:middle - width // 20]),
               np.median(ink[middle + width // 20:middle + width // 5])) > .023:
            candidates.append((end - start, middle))
    return int(max(candidates)[1]) if candidates else None


def bind_page_questions(blocks, lines, width, height, gutter=None):
    """Resolve numbered regions in column reading order, independently of provider block order.

    Lines are (left, top, right, bottom, text). A line intersecting both columns
    cannot contribute material to either. Structured blocks supply candidates
    for missing numbers and an independent check of column ownership.
    """
    columns = [(0, gutter), (gutter, width)] if gutter else [(0, width)]
    lines = [line for line in lines if 0 <= line[0] < line[2] <= width and 0 <= line[1] < line[3] <= height]
    placed = []
    for left, right in columns:
        local = sorted((line for line in lines if left <= line[0] < line[2] <= right),
                       key=lambda line: (line[1], line[0]))
        candidates = [(line, match) for line in local if (match := _TITLE.match(line[4]))]
        if not candidates:
            continue
        margin = min(line[0] for line, _ in candidates)
        anchors = [(line, match) for line, match in candidates
                   if line[0] <= margin + (right - left) * .12]
        for index, (line, match) in enumerate(anchors):
            next_top = anchors[index + 1][0][1] if index + 1 < len(anchors) else height
            top = max(0, line[1] - 3)
            bottom = min((row[1] for row in local if line[3] <= row[1] < next_top
                          and _SECTION.match(row[4])), default=next_top - (3 if next_top < height else 0))
            number = int(match[1])
            conflict = bottom < line[3] or any(
                row[1] >= max(0, line[1] - (line[3] - line[1]) // 2)
                and row[1] < bottom and gutter and row[0] < gutter < row[2]
                for row in lines
            )
            # OCR may list side-by-side options a few pixels out of vertical order.
            body = [row for row in local if row != line and line[1] <= (row[1] + row[3]) // 2 < bottom]
            row_tolerance = max(1, (line[3] - line[1]) // 3)
            rows = []
            for word in body:
                if not rows or word[1] - rows[-1][0][1] > row_tolerance:
                    rows.append([])
                rows[-1].append(word)
            material = [match[2], *(" ".join(word[4] for word in sorted(row)) for row in rows)]
            stem, options = _strip_options_from_stem("\n".join(material))
            has_option_labels = any(re.match(r"^[A-D]\s*[.．、]", row[4]) for row in body)
            placed.append((number, (left, top, right, bottom), stem, options, conflict, has_option_labels))

    counts = Counter(number for number, *_ in placed)
    conflicts = {number for number, count in counts.items() if count > 1}
    for first, second in zip(placed, placed[1:]):
        if first[0] >= second[0]:
            conflicts.update((first[0], second[0]))

    results = {}
    for number, region, stem, options, conflict, has_option_labels in placed:
        if number in results:
            continue
        is_conflict = conflict or number in conflicts or not stem
        results[number] = {
            "number": str(number), "content": stem if not is_conflict else "",
            "options": options if not is_conflict else [], "has_options": bool(options) and not is_conflict,
            "type": "选择题" if has_option_labels and not options else detect_question_type(stem, options, stem),
        }
        if is_conflict:
            results[number]["review_reason"] = REVIEW
        else:
            results[number]["page_region"] = region

    for block in blocks:
        raw = str(block.get("number") or "").strip()
        if not raw.isdecimal():
            continue
        number = int(raw)
        question = results.setdefault(number, {"number": raw, "type": block.get("type", "未知"),
                                               "content": "", "review_reason": REVIEW})
        region = question.get("page_region")
        pos = block.get("position") or {}
        if not isinstance(pos, dict):
            continue
        x, y, span = pos.get("x"), pos.get("y"), pos.get("width")
        if region:
            if block.get("type") in ("选择题", "单选题", "多选题") and not question["options"]:
                question["type"] = block["type"]
            if gutter and isinstance(x, (int, float)) and isinstance(span, (int, float)) and span > 0:
                left, _, right, _ = region
                if x + span <= left or x >= right:
                    _mark_conflict(question)
                    continue
            if block.get("figure_boxes"):
                question["figure_boxes"] = block["figure_boxes"]
                question["figure_canvas"] = block.get("figure_canvas")
        elif number not in counts and isinstance(x, (int, float)) and isinstance(y, (int, float)):
            # A numbered block inside a different region may be a missed boundary.
            for candidate in results.values():
                current = candidate.get("page_region")
                if current:
                    left, top, right, bottom = current
                    if left <= x < right and top + (bottom - top) / 5 < y < bottom:
                        _mark_conflict(candidate)
    return [results[number] for number in sorted(results)]


def aliyun_lines(raw, width, height):
    if (raw.get("width"), raw.get("height")) != (width, height):
        return []
    lines = []
    for word in raw.get("prism_wordsInfo") or []:
        points = word.get("pos") or []
        text = (word.get("word") or "").strip()
        if text and points:
            xs, ys = zip(*((point["x"], point["y"]) for point in points))
            lines.append((min(xs), min(ys), max(xs), max(ys), text))
    return lines


def baidu_lines(raw, include_numbered_mixed=False, *, include_handwriting=False):
    lines = []
    for word in raw.get("words_result") or []:
        pos = word.get("location")
        text = (word.get("words") or "").strip()
        if pos and text and (include_handwriting or word.get("type") != "handwriting"
                             or include_numbered_mixed and _TITLE.match(text)):
            x, y = pos["left"], pos["top"]
            lines.append((x, y, x + pos["width"], y + pos["height"], text))
    return lines


def reconcile_placements(primary, alternate):
    """Preserve uncertainty when two page recognizers disagree about a region."""
    fallback = {question["number"]: question for question in alternate}
    for question in primary:
        region = question.get("page_region")
        other = fallback.get(question["number"], {}).get("page_region")
        if region and other:
            left, top, right, bottom = region
            if (left, right) != (other[0], other[2]) or abs(top - other[1]) > (bottom - top) / 4:
                _mark_conflict(question)
    return primary


def _mark_conflict(question):
    question.pop("page_region", None)
    question.update(content="", options=[], has_options=False, review_reason=REVIEW)
