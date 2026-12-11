"""Validate and crop verified chemical structures from the source question image."""
import re

STRUCTURE_PROMPT = (
    "若有行内化学结构图，在原文位置写 [[structure:0]] 等占位，并返回 structures 数组。"
    "数组索引对应占位，每项为 {box:[左,上,右,下],description:可见结构描述}。"
    "边界框以当前题切片为基准，坐标归一化为 0 到 1000。"
    "保留双键、取代基和左右顺序。相同结构可复用占位，不要猜测看不清的键。"
)
STRUCTURE_VERIFY = "如有 structures，检查每个图框、行内位置、键数及描述。任一项不一致就不要确认该题。"
_MARKER = re.compile(r"\[\[structure:(\d{1,3})\]\]")


def attach_structures(material, pixels, save):
    structures = material.get("structures")
    content = material.get("content") or ""
    options = material.get("options") or []
    indices = {int(match[1]) for value in (content, *(opt["text"] for opt in options))
               for match in _MARKER.finditer(value)}
    if not indices:
        return material
    if not isinstance(structures, list) or len(structures) > 12 or indices != set(range(len(structures))):
        raise ValueError("化学结构图与题干引用不匹配")
    height, width = pixels.shape[:2]
    crops = []
    descriptions = []
    for item in structures:
        box = item.get("box") if isinstance(item, dict) else None
        description = item.get("description") if isinstance(item, dict) else None
        if (not isinstance(box, list) or len(box) != 4 or any(type(v) is not int for v in box)
                or not (0 <= box[0] < box[2] <= 1000 and 0 <= box[1] < box[3] <= 1000)
                or not isinstance(description, str) or not description.strip() or len(description) > 250):
            raise ValueError("化学结构图定位数据无效")
        left, top, right, bottom = [round(v * (width if i % 2 == 0 else height) / 1000) for i, v in enumerate(box)]
        if right <= left or bottom <= top:
            raise ValueError("化学结构图裁切区域为空")
        crops.append(pixels[top:bottom, left:right])
        descriptions.append(description.strip())
    figure_paths = [save(index, crop) for index, crop in enumerate(crops)]
    return {**material, "figure_paths": figure_paths, "has_figure": True,
            "figure_description": "；".join(f"结构图 {i + 1}：{d}" for i, d in enumerate(descriptions)),
            "use_figure_description": True}
