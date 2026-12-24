"""通用题干解析：拆分题干中的选项并推断题型。"""
import re
from typing import Dict, List, Tuple


def _strip_options_from_stem(stem: str) -> Tuple[str, List[Dict]]:
    """从题干字符串里剥离出选项。"""
    options = []
    dollar_opt_pattern = re.compile(r'\$\$\s*([A-H])\s*[\.、\)）]\s*([^$]+?)\s*\$\$')
    matches = dollar_opt_pattern.findall(stem)
    if matches:
        for label, text in matches:
            options.append({"label": label, "text": text.strip()})
        stem = dollar_opt_pattern.sub('', stem)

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

    stem = re.sub(r'\s+[A-H]?\s*\d*\s*$', '', stem).strip()
    stem = stem.rstrip('.,;:')
    return stem, options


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
    if re.search(r"[（(]\s*[)）]", stem):
        return "填空题"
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
