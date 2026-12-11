# pylint: skip-file
"""
文本分析工具
===========
从题目文本中提取特征（学科、是否含图形）。

【使用方式】
    from app.utils.text_analysis import has_figure, detect_subject

    if has_figure(q["content"]):
        ...
    subject = detect_subject(q["content"])
"""

from typing import Set

# 图形关键词集合（含中文描述 + 数学符号 + 物理/化学/通用）
_FIGURE_KEYWORDS: Set[str] = {
    "如图", "下图", "图中",
    "△", "∠", "⊙",
    "坐标", "函数图像",
    "电路", "实验装置", "示意图", "图表",
}

# 学科关键词（用于判断题目所属学科）
_MATH_KEYWORDS = ("△", "∠", "√", "函数", "方程")
_PHYSICS_KEYWORDS = ("电路", "电阻", "电压", "电流", "力")
_CHEMISTRY_KEYWORDS = ("反应", "元素", "溶液", "实验装置")


def has_figure(text: str) -> bool:
    """
    通过关键词判断题目是否引用图形

    Args:
        text: 题目文本

    Returns:
        是否含图形引用关键词
    """
    if not text:
        return False
    return any(kw in text for kw in _FIGURE_KEYWORDS)


def detect_subject(text: str) -> str:
    """
    通过关键词判断题目所属学科

    Args:
        text: 题目文本

    Returns:
        "数学" / "物理" / "化学" / "通用"
    """
    if not text:
        return "通用"
    if any(kw in text for kw in _MATH_KEYWORDS):
        return "数学"
    if any(kw in text for kw in _PHYSICS_KEYWORDS):
        return "物理"
    if any(kw in text for kw in _CHEMISTRY_KEYWORDS):
        return "化学"
    return "通用"


__all__ = ["has_figure", "detect_subject"]