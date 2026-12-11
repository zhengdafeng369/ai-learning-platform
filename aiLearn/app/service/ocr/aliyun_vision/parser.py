# app/service/ocr/aliyun_vision/parser.py
"""题目解析 + 题型判断（普通/结构化切题共用）。"""
import re
from typing import Any, Dict, List, Optional, Tuple


def _sort_words_by_position(words):
    """按阅读顺序排序：先 y（从上到下），同 y 再按 x（从左到右）

    阿里云 prism_wordsInfo 返回顺序不一定是阅读顺序，直接用会拼出语序错乱的题干。
    统一按 pos[0] 的 (y, x) 排序。
    """
    def _key(w):
        pos = w.get("pos", [])
        if not pos:
            return (0, 0)
        first = pos[0]
        if isinstance(first, dict):
            return (first.get("y", 0), first.get("x", 0))
        if isinstance(first, (list, tuple)) and len(first) >= 2:
            return (first[1], first[0])
        return (0, 0)
    return sorted(words, key=_key)


def normalize_equation_blank(stem: str) -> str:
    """Restore a terminal answer line when OCR leaves a digit plus a stray quote."""
    if "方程" not in stem or "$$" not in stem or "“" in stem or '"' in stem:
        return stem
    return re.sub(r"(的解为|的解是)\s*[0-9][”’]\s*[。.]?$", r"\g<1>____", stem)


def clean_recovered_angle_blank(stem: str) -> str:
    """Remove the diagram-caption OCR tail from a recovered angle fill-in."""
    if not re.search(r"[（(]\s*第\s*\d+\s*题\s*[）)]", stem):
        return stem
    match = re.match(r"^(.+?则)(?:∠|△|L|∟)\s*([A-Z]{3})\s*的度数为(?=\s|[_＿]|$)", stem)
    if not match:
        return stem
    lead = re.sub(r"(?<![A-Z])[L∟](?=[A-Z]{3}\s*[=＝])", "∠", match[1])
    return f"{lead}∠{match[2]}的度数为____"


def parse_subject(subject: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    """解析普通/结构化 page_list->subject_list 中的单条记录（用于普通切题）。"""
    ids = subject.get("ids", [])
    if not ids:
        return None
    prism_words = subject.get("prism_wordsInfo", [])
    # 新增：按坐标排序，保证题干语序正确（阿里云返回顺序不一定是阅读顺序）
    prism_words = _sort_words_by_position(prism_words)
    raw_text = subject.get("text", "")
    stem_parts, options, formulas = [], [], []
    for word_info in prism_words:
        word = word_info.get("word", "").strip()
        classify = word_info.get("recClassify", 0)
        if not word:
            continue
        if classify == 51 or "$$" in word:
            formulas.append(word)
        if _is_option(word):
            clean = _strip_dollar_wrapper(word)
            options.append({
                "label": clean[0] if clean else word[0],
                "text": clean[2:].strip() if len(clean) > 2 else clean,
            })
        else:
            stem_parts.append(word)
    stem = " ".join(stem_parts).strip()
    if not stem:
        stem = raw_text.split(" A.")[0].split(" $$A")[0].strip()
    if not stem and raw_text:
        stem = raw_text[:100]

    if not options:
        stem = normalize_equation_blank(stem)
    question_type = detect_question_type(stem, options, raw_text)

    position = {}
    content_list = subject.get("content_list_info", [])
    if content_list:
        pos_list = content_list[0].get("pos", [])
        if len(pos_list) >= 2:
            xs = [int(p["x"]) for p in pos_list]
            ys = [int(p["y"]) for p in pos_list]
            position = {"x": min(xs), "y": min(ys),
                        "width": max(xs) - min(xs), "height": max(ys) - min(ys)}

    y_min, y_max = None, None
    if content_list:
        all_ys = []
        for item in content_list:
            for p in item.get("pos", []):
                try:
                    all_ys.append(int(p["y"]))
                except (KeyError, ValueError, TypeError):
                    continue
        if all_ys:
            y_min = min(all_ys)
            y_max = max(all_ys)

    return {
        "number": ids[0], "type": question_type, "content": stem,
        "options": options, "formulas": formulas,
        "has_formula": len(formulas) > 0, "has_options": len(options) > 0,
        "student_answer": None, "position": position,
        "y_min": y_min, "y_max": y_max,
    }


def parse_structed_subject(subject: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    """解析精细版结构化切题 part_info -> subject_list 中的单条记录。"""
    text = subject.get("text", "").strip()
    if not text:
        return None

    # 增强题号提取：只在题干开头附近找题号
    # ⚠️ 分隔符只认 "." / "、" / "题"，不能把 ")" 当分隔符：
    #    续页小问形如 "(2)解不等式组…"，含 ")" 时会误判成"第2题"，
    #    导致跨页小问被当成独立题目（曾出现 2#2 重号问题）。
    number = "?"
    head = text[:16]
    m = re.match(r'^\s*[^\d]{0,4}?(\d{1,3})\s*[.．、](?!\d)', head)
    if not m:
        m = re.search(r'第\s*(\d{1,3})\s*[题.．、]', head)
    if m:
        number = m.group(1)
    else:
        m2 = re.match(r'^\s*(\d{1,3})', head)
        if m2:
            number = m2.group(1)

    # 提取坐标
    pos_list = subject.get("pos_list", [])
    position = {}
    if pos_list:
        pts = pos_list[0]
        if len(pts) >= 2:
            xs = [int(p["x"]) for p in pts]
            ys = [int(p["y"]) for p in pts]
            position = {"x": min(xs), "y": min(ys),
                        "width": max(xs) - min(xs), "height": max(ys) - min(ys)}

    # 提取题干和选项
    options = []
    element_list = subject.get("element_list", [])
    stem_parts = []
    for el in element_list:
        el_text = el.get("text", "").strip()
        if el.get("type") == 1:
            if el_text:
                options.append({"label": el_text[0], "text": el_text[2:] if len(el_text) > 2 else el_text})
        else:
            if el_text:
                stem_parts.append(el_text)

    stem = " ".join(stem_parts) if stem_parts else text
    if not options:
        stem = normalize_equation_blank(stem)
    qtype = detect_question_type(stem, options, text)
    # 兜底：如果 element_list 没能分出选项，用正则从 stem 里剥离
    if len(options) < 4:
        clean_stem, inline_options = _strip_options_from_stem(stem)
        if inline_options:
            by_label = {opt["label"]: opt for opt in inline_options}
            by_label.update((opt["label"], opt) for opt in options)
            stem, options = clean_stem, [by_label[label] for label in sorted(by_label)]
    return {
        "number": number,
        "type": qtype,
        "content": stem,
        "options": options,
        "formulas": [],
        "has_formula": False,
        "has_options": len(options) > 0,
        "student_answer": None,
        "position": position,
        "y_min": position.get("y", 0),
        "y_max": position.get("y", 0) + position.get("height", 0),
    }


def _strip_options_from_stem(stem: str) -> Tuple[str, List[Dict]]:
    """从题干字符串里剥离出选项（兜底，处理 element_list 未分选项的情况）"""
    # 匹配 "A. xxx B. xxx C. xxx D. xxx" 或 "$$A . xxx$$ $$B . xxx$$" 格式
    # 两种模式：
    # 1. $$A . xxx$$ $$B . xxx$$
    # 2. A. xxx B. xxx C. xxx D. xxx
    options = []

    # 模式1：$$A . xxx$$ 格式
    dollar_opt_pattern = re.compile(r'\$\$\s*([A-H])\s*[\.、\)）]\s*([^$]+?)\s*\$\$')
    matches = dollar_opt_pattern.findall(stem)
    if matches:
        for label, text in matches:
            options.append({"label": label, "text": text.strip()})
        # 从 stem 里删掉所有 $$A . xxx$$ 部分
        stem = dollar_opt_pattern.sub('', stem)

    # Inline options can contain Latin letters, e.g. “B.6πcm C.9πcm D.27πcm”.
    if not options:
        markers = list(re.finditer(r'(?<![A-Za-z])([A-H])\s*[.．、:：\)）]\s*', stem))
        labels = [m.group(1) for m in markers]
        if len(labels) >= 2 and all(ord(b) - ord(a) == 1 for a, b in zip(labels, labels[1:])):
            options = [
                {"label": marker.group(1),
                 "text": stem[marker.end():markers[i + 1].start() if i + 1 < len(markers) else len(stem)].strip()}
                for i, marker in enumerate(markers)
            ]
            stem = stem[:markers[0].start()]

    # 清理题干尾部的残留字符（如 "6"、"A"、"D"）
    stem = re.sub(r'\s+[A-H]?\s*\d*\s*$', '', stem).strip()
    stem = stem.rstrip('.,;:')

    return stem, options

def parse_structed_item(item: Any) -> Optional[Dict[str, Any]]:
    """解析 structuredInfos 单条记录（兼容老版本格式）。"""
    try:
        if not isinstance(item, dict):
            return None
        number = item.get("number") or item.get("id") or item.get("questionId") or "?"
        stem = item.get("stem") or item.get("title") or item.get("content") or ""
        if isinstance(stem, dict):
            stem = stem.get("text") or stem.get("content") or ""
        raw_options = item.get("options") or []
        options = []
        if isinstance(raw_options, list):
            for i, opt in enumerate(raw_options):
                if isinstance(opt, dict):
                    label = opt.get("label") or opt.get("name") or chr(ord("A") + i)
                    text = opt.get("text") or opt.get("content") or ""
                else:
                    label = chr(ord("A") + i)
                    text = str(opt)
                options.append({"label": str(label), "text": str(text)})
        qtype = item.get("type") or item.get("questionType") or "未知"
        if not stem and not raw_options:
            return None
        return {
            "number": str(number).strip(".、)） "),
            "type": qtype,
            "content": (stem or "").strip(),
            "options": options,
            "formulas": item.get("formulas") or [],
            "has_formula": bool(item.get("formulas")),
            "has_options": bool(options),
            "student_answer": None,
            "position": item.get("position") or item.get("pos") or {},
        }
    except Exception:
        return None


def detect_question_type(stem: str, options: List[dict], raw_text: str) -> str:
    """根据题干与选项推断题型。"""
    if options:
        if len(options) == 2 and all(
                opt.get("label") in ["A", "B"]
                and any(kw in opt.get("text", "") for kw in ["正确", "错误", "对", "错"])
                for opt in options
        ):
            return "判断题"
        if any(kw in stem for kw in ["多项", "不定项", "多选"]):
            return "多选题"
        return "选择题"
    if any(kw in stem for kw in ["判断正误", "判断对错", "是否正确", "请判断"]):
        return "判断题"
    if any(kw in stem for kw in ["填空", "填写", "填入", "补充完整", "补全"]):
        return "填空题"
    if "___" in stem or "____" in stem or "——" in stem:
        return "填空题"
    # 只把"空括号"当填空标志（如"（ ）"/"()"），
    # 不能把任意 "(" 都判成填空题：计算题里的 "(1)"、"(3-π)" 会因此误判。
    if re.search(r"[（(]\s*[)）]", stem):
        return "填空题"
    # 解答类关键词要放在括号判断之前，避免 "(1)计算…" 被判成填空题
    if any(kw in stem for kw in ["解答", "计算", "求解", "证明", "求证", "化简", "求值"]):
        return "解答题"
    if any(kw in stem for kw in ["画出", "作图", "绘制", "作出"]):
        return "作图题"
    if any(kw in stem for kw in ["实验", "探究", "实验装置"]):
        return "实验题"
    if any(kw in stem for kw in ["简述", "简答", "说明理由", "为什么"]):
        return "简答题"
    if any(kw in stem for kw in ["阅读下列", "阅读下面", "根据材料"]):
        return "阅读题"
    if any(kw in stem for kw in ["作文", "写作", "书面表达"]):
        return "写作题"
    if any(kw in stem for kw in ["翻译", "英译中", "中译英"]):
        return "翻译题"
    if any(kw in stem for kw in ["默写", "背诵", "名句默写"]):
        return "默写题"
    if any(kw in stem for kw in ["(1)", "(2)", "(3)", "①", "②", "③"]):
        return "综合题"
    if any(kw in stem for kw in ["已知", "求证", "求", "证明"]):
        return "解答题"
    return "未知"


def _strip_dollar_wrapper(text: str) -> str:
    """去掉文本外层所有 $ / $$ 包裹（循环剥离，处理嵌套和带空格的变体）。"""
    clean = text.strip()
    # 循环剥离：$$A...$$ / $A...$ / $$ A ... $$ 等变体都能处理
    changed = True
    while changed:
        changed = False
        if clean.startswith("$$") and clean.endswith("$$") and len(clean) >= 4:
            clean = clean[2:-2].strip()
            changed = True
        elif clean.startswith("$") and clean.endswith("$") and len(clean) >= 2:
            clean = clean[1:-1].strip()
            changed = True
    return clean


def _is_option(word: str) -> bool:
    if not word or len(word) < 2:
        return False
    clean = _strip_dollar_wrapper(word)
    # 兜底：如果 _strip_dollar_wrapper 后首尾还有残留的 $（非配对场景），再剥一次
    while clean.startswith("$"):
        clean = clean[1:]
    while clean.endswith("$"):
        clean = clean[:-1]
    clean = clean.strip()
    if len(clean) < 2:
        return False
    if clean[0] in "ABCDEFGH" and clean[1] in ".、)） ．:：":
        return True
    if clean in ["正确", "错误", "对", "错", "√", "×", "✓", "✗"]:
        return True
    return False