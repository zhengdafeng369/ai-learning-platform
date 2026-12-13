"""修正 OCR 合并的相邻题目。

按行识别题号，并按行占比估算子题框，保持页内顺序和原有选项归属。
"""

import re
import unicodedata
from collections import Counter
from difflib import SequenceMatcher
from typing import Any, Dict, List, Optional, Tuple

from app.core.logger import logger

QUESTION_PATTERN = re.compile(r'^\s*(\d+)\s*[\.\、\)）]\s*')
OPTION_LINE_PATTERN = re.compile(r'^\s*[A-H]\s*[\.\、\)）]\s*')


def replace_printed_stem(question, stem):
    """Mark a source-confirmed replacement and retain the original printed score."""
    score_pattern = r"^\s*([（(]\s*\d+(?:[.．]\d+)?\s*分\s*[)）])"
    original = question.get("content") or ""
    number = re.escape(str(question.get("original_number") or question.get("number") or ""))
    number_pattern = rf"^\s*{number}\s*[.、．]\s*" if number else r"(?!)"
    original_score = re.match(score_pattern, re.sub(number_pattern, "", original, count=1))
    stem = re.sub(number_pattern, "", stem, count=1)
    recovered_score = re.match(score_pattern, stem)
    if original_score:
        stem = original_score[1] + " " + (stem[recovered_score.end():].lstrip() if recovered_score else stem)
    question["content"] = stem
    question["printed_material_recovered"] = True


def separate_inline_answer(question):
    """Remove leaked handwriting after an answer label only when the two readings agree."""
    answer = str(question.get("handwriting_text") or "").strip()
    label = r"(?:学生作答|作答|答题|Answer)\s*[:：]"
    answer = re.sub(rf"^\s*{label}\s*", "", answer, count=1, flags=re.IGNORECASE)
    if not answer:
        return False
    question["handwriting_text"] = answer
    stem = question.get("content") or ""
    parts = re.split(label, stem, maxsplit=1, flags=re.IGNORECASE)
    if len(parts) != 2 or not parts[0].strip():
        return False

    def comparable(value):
        return re.sub(r"[\W_]+", "", value, flags=re.UNICODE).casefold()

    recovered = comparable(answer)
    leaked = comparable(parts[1])
    if len(leaked) < 12 or not recovered:
        return False
    if SequenceMatcher(None, leaked[:2500], recovered[:2500], autojunk=False).ratio() < 0.62:
        return False
    question["content"] = parts[0].rstrip()
    return True


def _looks_like_option_line(line: str) -> bool:
    """判断一行是否是选择题选项行(A. / B、/ C) 等)。"""
    return bool(OPTION_LINE_PATTERN.match(line))



def _find_question_line_starts(lines: List[str]) -> List[int]:
    """
    在 content 的行列表里找出'题号行'的下标(复用 QUESTION_PATTERN, 并套用与本地切题
    一致的过滤: 数字>100 不当题号; 过短碎片不当题号)。返回按出现顺序、题号严格递增的下标。
    """
    starts: List[int] = []
    last_num = -1
    for i, line in enumerate(lines):
        if not line or not line.strip():
            continue
        m = QUESTION_PATTERN.match(line)
        if not m:
            continue
        try:
            num = int(m.group(1))
        except (TypeError, ValueError):
            continue
        if num > 100:
            continue
        if len(line.strip()) < 5 and num < 10:
            continue
        if num <= last_num:
            continue
        starts.append(i)
        last_num = num
    return starts



def _split_box_vertically(pos: dict, lines: List[str],
                          seg_ranges: List[Tuple[int, int]]) -> List[dict]:
    """
    按各段所占的'字符权重'把一个题目框在纵向上切成若干子框。OCR 只给整块一个 position,
    没有逐行 y, 这里用字符数比例近似切分高度(中文近等宽, 比例近似足以把相邻题分开, 远好于整块一刀切)。
    """
    try:
        y = int(pos.get('y', 0)); height = int(pos.get('height', 0))
        x = int(pos.get('x', 0)); width = int(pos.get('width', 0))
    except (TypeError, ValueError):
        return [dict(pos) for _ in seg_ranges]

    weights = [max(1, len(l)) for l in lines] if lines else [1]
    total = float(sum(weights)) or 1.0
    cum = [0.0]
    for w in weights:
        cum.append(cum[-1] + w)

    def y_of_line(idx: int) -> int:
        idx = max(0, min(idx, len(weights)))
        return int(y + height * (cum[idx] / total))

    boxes: List[dict] = []
    for (a, b) in seg_ranges:
        sy1 = y_of_line(a)
        sy2 = y_of_line(b)
        if sy2 <= sy1:
            sy2 = sy1 + max(20, height // max(1, len(seg_ranges)))
        boxes.append({'x': x, 'y': sy1, 'width': width, 'height': max(1, sy2 - sy1)})
    return boxes



def _split_single_block(q: dict) -> Optional[List[dict]]:
    """
    尝试把单个 block 拆成若干'一题一块'。处理两种串题形态:
      (a) 块内含两个及以上题号行 -> 按题号切开(如'3...+选项... 4...')。
      (b) 题干之前混入上一题残留的纯选项行(A./B./C./D. 连续若干行, 无题号) ->
          标记为 orphan, 交给'上一块'回收, 本题从题号行起算。
    Returns:
        None: 无需拆分(保持原块); list[dict]: 拆分后的若干块。
    """
    content = (q.get('content') or '')
    if not content.strip():
        return None
    lines = content.splitlines()
    if len(lines) <= 1:
        return None

    starts = _find_question_line_starts(lines)
    if not starts:
        return None

    first = starts[0]
    lead = lines[:first]
    lead_nonempty = [l for l in lead if l.strip()]
    has_orphan = bool(lead_nonempty) and all(
        _looks_like_option_line(l) for l in lead_nonempty)

    seg_bounds = list(starts)
    seg_bounds.append(len(lines))
    segs: List[Tuple[int, int, int]] = []
    for k in range(len(starts)):
        a = seg_bounds[k]
        b = seg_bounds[k + 1]
        if b <= a:
            continue
        segs.append((a, b, int(QUESTION_PATTERN.match(lines[a]).group(1))))

    if len(segs) <= 1 and not has_orphan:
        return None

    out_boxes = _split_box_vertically(
        q.get('position', {}), lines, [(a, b) for (a, b, _) in segs])
    new_blocks: List[dict] = []
    for (a, b, num), sub_pos in zip(segs, out_boxes):
        nb = dict(q)
        nb['content'] = '\n'.join(lines[a:b])
        nb['number'] = num
        nb['position'] = sub_pos
        nb['split_from_parent'] = True
        new_blocks.append(nb)

    if has_orphan and new_blocks:
        orphan_box = _split_box_vertically(
            q.get('position', {}), lines, [(0, first)])[0]
        new_blocks[0]['_pending_orphan_text'] = '\n'.join(lead_nonempty)
        new_blocks[0]['_pending_orphan_box'] = orphan_box

    return new_blocks if new_blocks else None



def _split_cross_question_blocks(
        questions: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """
    对阿里云切题结果做一次'串题块二次拆分', 输出'一题一块'的列表。
    - 块内多题号 -> 拆成多块;
    - 块顶残留的上一题选项 -> 回收进全局上一块(延伸上一块的下边界 + 文本)。
    全程 try 包裹: 拆分失败退回原始 questions, 绝不因拆分逻辑让识别整体崩。
    """
    if not questions:
        return questions
    try:
        out: List[Dict[str, Any]] = []
        for q in questions:
            split = _split_single_block(q)
            if not split:
                out.append(q)
                continue
            first_new = split[0]
            if '_pending_orphan_text' in first_new:
                orphan_text = first_new.pop('_pending_orphan_text')
                orphan_box = first_new.pop('_pending_orphan_box', None)
                if out and orphan_box:
                    prev = out[-1]
                    pp = dict(prev.get('position') or {})
                    try:
                        prev_y = int(pp.get('y', 0))
                        orphan_bottom = int(orphan_box.get('y', 0)) + int(orphan_box.get('height', 0))
                        if orphan_bottom > prev_y + int(pp.get('height', 0)):
                            pp['height'] = max(int(pp.get('height', 0)), orphan_bottom - prev_y)
                            prev['position'] = pp
                    except (TypeError, ValueError):
                        pass
                    prev_content = prev.get('content') or ''
                    prev['content'] = (prev_content + '\n' + orphan_text) if prev_content else orphan_text
                    logger.info('   回收上一题残留选项 %d 字, 并入第%s题',
                                len(orphan_text), prev.get('number', '?'))
            logger.info('   串题块(原题号%s)按题号二次拆分为 %d 块: %s',
                        q.get('number', '?'), len(split),
                        [b.get('number') for b in split])
            out.extend(split)
        return out
    except Exception as e:
        logger.warning('串题拆分异常, 已退回原始切题结果: %s', e)
        return questions




def is_choice(question):
    """从切题的题型或结构化选项识别客观选择题。"""
    return question.get("type") in ("选择题", "单选题", "多选题") or bool(question.get("options"))


def choice_handwriting(value):
    """只接受独立选项序列，忽略空代码块和模型附加说明。"""
    value = unicodedata.normalize("NFKC", value).strip().upper()
    if value.startswith("```") and value.endswith("```"):
        value = re.sub(r"^```(?:TEXT|PLAINTEXT)?[ \t]*\n?", "", value)[:-3].strip()
    value = value.strip("() 	")
    if not re.fullmatch(r"[A-H](?:[、,\s]*[A-H]){0,7}", value):
        return ""
    return "".join(dict.fromkeys(re.findall(r"[A-H]", value)))


def align_choice_crops(questions, bounds, image_size, page_index):
    """用通用 OCR 的题首坐标纠正选择题切片，且图像尺寸必须与坐标系一致。"""
    height, width = image_size
    counts = Counter(str(question.get("number") or "").strip() for question in questions)
    for question in questions:
        number = str(question.get("number") or "").strip()
        span = bounds.get(number)
        if counts[number] != 1 or not is_choice(question) or not span or span[:2] != (width, height):
            continue
        _, _, top, bottom = span
        previous = (question.get("y_min"), question.get("y_max"))
        question["y_min"], question["y_max"] = top, bottom
        if previous != (top, bottom):
            logger.info("选择题切片按题号重定位，page=%d，question=%s，original=%s，aligned=%s",
                        page_index + 1, number, previous, (top, bottom))
