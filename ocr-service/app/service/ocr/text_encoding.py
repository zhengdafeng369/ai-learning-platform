"""识别结果文本编码修复。

少数 OCR/视觉网关会把 UTF-8 字节先按 Latin-1 解码，再重新编码成 UTF-8，
从而产生 ``å¨`` 这一类可逆的中文乱码。修复只对能完整往返且明显包含
乱码特征的字符串生效，普通英文、数字和正常中文保持不变。
"""

MOJIBAKE_MARKERS = set("ÃÂÄÅÆÇÐÑÒÓÔÕÖØÙÚÛÜÝÞßàáâãäåæçèéêëìíîïðñòóôõö÷øùúûüýþ")


def _repair_fragment(value):
    try:
        candidate = value.encode("latin1").decode("utf-8")
    except (UnicodeEncodeError, UnicodeDecodeError):
        return value
    if candidate == value:
        return value
    marker_count = sum(char in MOJIBAKE_MARKERS for char in value)
    candidate_cjk = sum("\u4e00" <= char <= "\u9fff" for char in candidate)
    original_cjk = sum("\u4e00" <= char <= "\u9fff" for char in value)
    if marker_count < 2 or candidate_cjk <= original_cjk:
        return value
    return candidate


def repair_mojibake(value):
    if value is None or not isinstance(value, str) or not value or "\ufffd" in value:
        return value
    # 正常中文与乱码混在同一个字段时，只尝试修复 Latin-1 可表示的片段。
    parts = []
    changed = False
    current = []
    for char in value:
        if ord(char) <= 0xFF:
            current.append(char)
            continue
        if current:
            fragment = "".join(current)
            repaired = _repair_fragment(fragment)
            parts.append(repaired)
            changed |= repaired != fragment
            current = []
        parts.append(char)
    if current:
        fragment = "".join(current)
        repaired = _repair_fragment(fragment)
        parts.append(repaired)
        changed |= repaired != fragment
    return "".join(parts) if changed else value

