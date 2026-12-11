"""Reconstruct answer-card responses from spatially bounded OCR evidence."""

import re


# A printed score is stronger evidence than a bare number in an instruction list.
_SCORED = re.compile(r"^([1-9]\d{0,2})[.．、]?\s*(?:[（(]\s*([1-9]\d?)\s*[）)]\s*)?[（(]\s*\d+(?:\.\d+)?\s*分\s*[）)]\s*")
_LONG_SECTION = re.compile(r"^(?:非选择题|主观题|解答题|简答题|问答题)")
_UNSCORED = re.compile(r"^([1-9]\d{0,2})[.．、]\s*(\S.*)$")
_SUBPART = re.compile(r"^([（(]\s*[1-9]\d?\s*[）)])\s*(?:[（(]\s*\d+\s*分\s*[）)])?\s*")
_ADMIN = re.compile(r"^(?:注意事项|请在各题目的答题区域|考生号|贴条形码区|此栏考生禁填|非选择题|选择题)")
_OPTION_BOX = re.compile(r"[\[［(（]\s*([✓✔√]?)\s*([A-H])\s*([✓✔√]?)\s*[\]］)）]")
_CHOICE_ROW = re.compile(r"^([1-9]\d{0,2})[.．、]?\s*(?=[\[［])")


def _row_center(row):
    return (row[1] + row[3]) // 2


def _columns(width, height, lines):
    """Infer column boundaries from parallel question anchors and OCR line geometry."""
    anchors = [row for row in lines if _SCORED.match(row[4]) or _CHOICE_ROW.match(row[4])]
    # A column cut requires question starts on both sides and vertically overlapping
    # content. This keeps successive, indented blocks in single-column cards together.
    starts = sorted({row[0] for row in anchors})
    for left, right in zip(starts, starts[1:]):
        if right - left < width * .13:
            continue
        before = [row for row in anchors if row[0] <= left]
        after = [row for row in anchors if row[0] >= right]
        if min(len(before), len(after)) < 2:
            continue
        overlap = (min(max(map(_row_center, before)), max(map(_row_center, after)))
                   - max(min(map(_row_center, before)), min(map(_row_center, after))))
        if overlap < height * .08:
            continue
        # Prefer the rightmost low-crossing position close to the next column's
        # question margin. A line crossing that boundary is unsafe to assign.
        candidates = range(max(left + 1, right - round(width * .10)), right + 1,
                           max(1, round(width * .004)))
        cut = min(candidates, key=lambda x: (sum(row[0] < x < row[2] for row in lines), -x))
        crossing = sum(row[0] < cut < row[2] for row in lines)
        if crossing > max(2, len(lines) * .12):
            continue
        right_lines = [row for row in lines if row[0] >= cut]
        return [(0, cut), *((lo + cut, hi + cut) for lo, hi in _columns(
            width - cut, height, [(x1 - cut, y1, x2 - cut, y2, value)
                                  for x1, y1, x2, y2, value in right_lines]))]
    return [(0, width)]


def card_answer_line(number, answer):
    """The legacy matcher treats line-leading numbers as new questions."""
    return f"{number}. " + " ".join(answer.splitlines()).strip()


def spatial_card_text(image, lines):
    """Emit numbered responses only after assigning OCR lines to bounded regions."""
    height, width = image.shape[:2]
    lines = [row for row in lines if 0 <= row[0] < row[2] <= width and 0 <= row[1] < row[3] <= height]
    output = []
    for left, right in _columns(width, height, lines):
        local = sorted((row for row in lines if left <= row[0] < row[2] <= right),
                       key=lambda row: ((row[1] + row[3]) // 2, row[0]))
        anchors = [(row, match) for row in local if (match := _SCORED.match(row[4]))]
        # Choice rows can sit beside each other and do not follow long-answer order.
        # Require an explicit mark inside a labeled box; unnumbered notes stay unassigned.
        for row in local:
            if not (choice := _CHOICE_ROW.match(row[4])):
                continue
            boxes = _OPTION_BOX.findall(row[4][choice.end():])
            if len(boxes) >= 2 and (marked := "".join(label for before, label, after in boxes if before or after)):
                output.append(f"{choice[1]}. {marked}")
        # Unscored headings are safe candidates only below an explicit long-answer
        # section title. Before that, numbered notices look like bare question titles.
        section = next((_row_center(row) for row in local if _LONG_SECTION.match(row[4])), None)
        if not anchors and section is not None:
            anchors = [(row, match) for row in local
                       if _row_center(row) > section and (match := _UNSCORED.match(row[4]))]
        if not anchors:
            continue
        margin = min(row[0] for row, _ in anchors)
        anchors = [(row, match) for row, match in anchors if row[0] <= margin + (right - left) * .12]
        for index, (anchor, match) in enumerate(anchors):
            number = match[1]
            first_part = match[2] if match.re is _SCORED else None
            start = (anchor[1] + anchor[3]) // 2
            end = ((anchors[index + 1][0][1] + anchors[index + 1][0][3]) // 2
                   if index + 1 < len(anchors) else height)
            first = (anchor[4][match.end():] if match.re is _SCORED else match[2]).strip()
            parts = [f"（{first_part}）{first}" if first_part and first else first]
            option_text = " ".join(row[4] for row in local
                                   if row != anchor and abs((row[1] + row[3]) // 2 - start)
                                   <= max(2, (anchor[3] - anchor[1]) // 2))
            boxes = _OPTION_BOX.findall(first + " " + option_text)
            if len(boxes) >= 2:
                if marked := "".join(label for before, label, after in boxes if before or after):
                    output.append(f"{number}. {marked}")
                continue
            for row in local:
                if row == anchor or not start <= (row[1] + row[3]) // 2 < end:
                    continue
                value = row[4]
                if _ADMIN.match(value) or _OPTION_BOX.search(value) or re.match(r"^[A-H\s✓✔√]+$", value):
                    continue
                if part := _SUBPART.match(value):
                    value = part[1] + value[part.end():]
                parts.append(value)
            if answer := "\n".join(part for part in parts if part):
                output.append(card_answer_line(number, answer))
    return "\n".join(output)
