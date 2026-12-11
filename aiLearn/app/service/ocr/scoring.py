"""Read printed point values before question normalization changes the numbering."""
import re
from decimal import Decimal

_POINTS = r"\d{1,2}(?:[.．]\d{1,2})?"
_SECTION = re.compile(r"^[\s一二三四五六七八九十\d、．.：:]*((?:单项|多项)?选择|填空|解答|判断)题")
_PER = re.compile(rf"每(?:小|一)?题\s*({_POINTS})\s*分")
_COUNT = re.compile(r"共\s*(\d{1,2})\s*(?:个)?(?:小题|题)")
_TOTAL = re.compile(rf"共\s*({_POINTS})\s*分")
_LEADING = re.compile(rf"^\s*(?:\d{{1,3}}\s*[.．、]\s*)?[（(]\s*({_POINTS})\s*分\s*[）)]")
_TRAILING = re.compile(rf"[（(]\s*({_POINTS})\s*分\s*[）)]\s*[。.]?$")


def section_scores(lines, anchors):
    """Bind a section heading to the first printed question number below it."""
    rules = []
    for index, (line, y) in enumerate(lines):
        declared = re.search(r"满分\s*([1-9]\d{1,2}(?:[.．]\d{1,2})?)\s*分", line)
        if declared:
            rules.append((0, None, "满分", Decimal(declared[1].replace("．", "."))))
        match = _SECTION.match(line)
        if not match:
            continue
        # Some OCR responses place the parenthesized scoring text on a second line.
        following = lines[index + 1:index + 2]
        if following and re.match(r"^\s*[（(]\s*(?:每|本|共)", following[0][0]):
            line += following[0][0]
        starts = [(number, top) for number, top in anchors if top > y]
        if not starts:
            continue
        start, first_top = starts[0]
        kind = match[1]
        if kind == "选择":
            instructions = "".join(value for value, top in lines[index:index + 8] if top < first_top)
            if re.search(r"多[个项].{0,5}符合|部分选对|有选错", instructions):
                kind = "多项选择"
        per, count, total = _PER.search(line), _COUNT.search(line), _TOTAL.search(line)
        score = Decimal(per[1].replace("．", ".")) if per else None
        size = int(count[1]) if count else None
        if score and size is None and total:
            quotient = Decimal(total[1].replace("．", ".")) / score
            if quotient == quotient.to_integral_value():
                size = int(quotient)
        rules.append((start, size, kind, score))
    return rules


def assign_printed_scores(questions, rules):
    """Prefer a score printed on the question, then the applicable section rule."""
    ordered = sorted((rule for rule in rules if rule[0] > 0), key=lambda rule: rule[0])
    for question in questions:
        stem = question.get("content", "")
        # A trailing point value on a later line can belong to just one subquestion.
        trailing = _TRAILING.search(stem) if "\n" not in stem and not re.search(r"[（(][2-9][）)]", stem) else None
        explicit = _LEADING.match(stem) or trailing
        original_number = str(question.get("original_number") or "")
        if explicit is None and original_number.isdecimal():
            explicit = re.search(
                rf"(?<!\d){original_number}\s*[.．、]\s*[（(]\s*({_POINTS})\s*分\s*[）)]",
                stem.split("\n", 1)[0],
            )
        score = Decimal(explicit[1].replace("．", ".")) if explicit else None
        number = str(question.get("raw_no") or question.get("original_number") or "").strip()
        if number.isdecimal() and not question.get("number_adjusted"):
            number = int(number)
            rule = next((r for r in reversed(ordered) if r[0] <= number), None)
            if rule:
                start, size, kind, points = rule
                qtype = question.get("type", "")
                if ((size is not None and number < start + size)
                        or (size is None and kind.replace("单项", "").replace("多项", "") in qtype)):
                    if score is None and points is not None:
                        score = Decimal(points)
                    if kind == "多项选择" and question.get("options"):
                        question["type"] = "多选题"
                    elif kind == "填空" and not question.get("options"):
                        question["type"] = "填空题"
        question["score"] = score


def awarded_score(maximum, status, proposed=None, objective=False):
    if maximum is None or status == "ungraded":
        return None
    if status == "blank" or (objective and status != "correct"):
        return Decimal(0)
    if objective or (status == "correct" and proposed is None):
        return maximum
    proposed = Decimal(str(proposed or 0))
    return min(maximum, max(Decimal(0), proposed)) if proposed.is_finite() else None

def same_fill_answer(submitted, expected):
    """Compare fill answers without deleting significant digits, punctuation or signs."""
    def normalize(value):
        value = re.sub(r"\s+", "", str(value or "")).replace("＝", "=").replace("−", "-")
        value = value.strip("$").removeprefix(r"\(").removesuffix(r"\)")
        value = re.sub(r"\\sqrt\{(\d+)\}", r"√\1", value)
        return re.sub(r"^\\(?:d|t)?frac\{(-?\d*(?:√\d+)?)\}\{([1-9]\d*)\}$", r"\1/\2", value)

    value = normalize(submitted)
    return bool(value) and value == normalize(expected)


def incomplete_subquestions(content):
    """A visible first subquestion alone is insufficient evidence for the full item."""
    return bool(re.search(r"(?:[(（]\s*1\s*[)）]|第[一1]问)", content or "")
                and not re.search(r"(?:[(（]\s*2\s*[)）]|第[二2]问)", content or ""))
