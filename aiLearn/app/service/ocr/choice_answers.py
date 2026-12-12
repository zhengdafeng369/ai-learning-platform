"""Match choice identities by printed content, then translate into current labels."""

import re
import unicodedata

from app.service.ocr.question_blocks import choice_handwriting

CHOICE_TYPES = ("选择题", "单选题", "多选题")
_STORED_OPTION = re.compile(r"(?m)^【选项】\s*([A-H])[.．]\s*([^\n]+)")


def printed_text(value):
    # Preserve operators, braces, superscripts, punctuation and case.
    normalized = unicodedata.normalize("NFC", str(value or "")).strip()
    normalized = re.sub(r"\\(?:left|right)(?![A-Za-z])", "", normalized)
    return re.sub(r"\s+", "", normalized)


def split_stored_question(content):
    content = content or ""
    return (_STORED_OPTION.sub("", content).strip(),
            [{"label": label, "text": value} for label, value in _STORED_OPTION.findall(content)])


def option_map(options):
    # 兼容两种格式：dict {"label":"A","text":"..."} 或纯字符串 "A. ..."
    entries = []
    for item in options or []:
        if isinstance(item, str):
            text = item.strip()
            m = re.match(r"^([A-H])[\.、\s]\s*(.*)$", text)
            label = m.group(1).upper() if m else ""
            body = m.group(2) if m else text
            entries.append((label, printed_text(body)))
        elif isinstance(item, dict):
            entries.append((str(item.get("label", "")).strip().upper(),
                            printed_text(item.get("text"))))
    labels = {label for label, _ in entries}
    contents = {content for _, content in entries}
    if (len(entries) < 2 or len(labels) != len(entries) or len(contents) != len(entries)
            or any(not re.fullmatch(r"[A-H]", label) or not content for label, content in entries)):
        return {}
    return dict(entries)


def selected_contents(answer, options, multiple=False):
    choices = option_map(options)
    labels = choice_handwriting(str(answer or ""))
    if not labels or (not multiple and len(labels) != 1) or not set(labels) <= choices.keys():
        return None
    return frozenset(choices[label] for label in labels)


def translate_answer(answer, old_options, new_options, multiple=False):
    old, new = option_map(old_options), option_map(new_options)
    if not old or not new or set(old.values()) != set(new.values()):
        return None
    expected = selected_contents(answer, old_options, multiple)
    if expected is None:
        return None
    return "".join(sorted(label for label, content in new.items() if content in expected))


def translate_student_choice(answer, old_options, new_options, multiple=False):
    """Map only known selected options when OCR did not read the whole original list."""
    labels = choice_handwriting(str(answer or ""))
    target = option_map(new_options)
    if not labels or (not multiple and len(labels) != 1) or not target:
        return None
    mapped = []
    for label in labels:
        originals = [printed_text(item.get("text")) for item in old_options or []
                     if str(item.get("label", "")).strip().upper() == label]
        if len(originals) != 1 or not originals[0]:
            return None
        if sum(printed_text(item.get("text")) == originals[0] for item in old_options) != 1:
            return None
        replacement = next((key for key, value in target.items() if value == originals[0]), None)
        if not replacement:
            return None
        mapped.append(replacement)
    return "".join(sorted(mapped))


def compare_choice(student, standard, options, multiple=False):
    expected = selected_contents(standard, options, multiple)
    if expected is None:
        return "ungraded"
    if not student or not student.strip():
        return "blank"
    observed = selected_contents(student, options, multiple)
    if observed is None:
        return "ungraded"
    return "correct" if observed == expected else "wrong"


def relabel_solution_steps(steps, old_options, new_options):
    old, new = option_map(old_options), option_map(new_options)
    current = {content: label for label, content in new.items()}
    mapping = {label: current[content] for label, content in old.items() if content in current}
    if not any(label != replacement for label, replacement in mapping.items()):
        return steps
    pattern = re.compile(r"(选项\s*|选\s*|答案(?:为|是|[:：])\s*)([A-H])(?=$|[^A-Za-z])|\b([A-H])(?=\s*项)")
    return [pattern.sub(lambda m: (m[1] or "") + mapping.get(m[2] or m[3], m[2] or m[3]), step)
            for step in steps if isinstance(step, str)]
