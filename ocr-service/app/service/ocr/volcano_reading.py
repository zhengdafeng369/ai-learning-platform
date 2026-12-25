"""单题/答题卡重读，供单题重跑和识别反馈复用。

单题重读走本地优先/火山兜底的切题路由；独立答题卡仍使用 Seed。
"""
import re
import time

from app.core.logger import logger
from app.service.ocr import image_crops
from app.service.ocr import ocr_service as volcano
from app.service.ocr.answer_card_layout import card_answer_line
from app.service.ocr.recognition_router import route_cut_page
from app.service.ocr.volcengine_seed import recognize as seed_recognize


CARD_PROMPT = (
    "这是独立答题卡图片。请只识别学生明确填写或勾选的答案，忽略姓名、学号、"
    "注意事项、页脚、印刷题干、分值和未标记选项。按题号合并同一题的全部小问。"
    "空白或无法确认时不要猜测。严格只返回 JSON："
    '{"answers":[{"number":"1","answer":"A"}]}。'
)


def read_card_volcano(image, service, collector):
    """用火山 Seed 读取整页答题卡，并输出题号. 答案 的逐行文本。"""
    started = time.monotonic()
    encoded = service._encode_crop_to_png_bytes(image)
    if not encoded:
        raise ValueError("image_encode_failed")
    result = seed_recognize(encoded, CARD_PROMPT)
    rows = result.get("answers") if isinstance(result, dict) else None
    if not isinstance(rows, list):
        raise ValueError("invalid_answer_card_result")
    lines = []
    for row in rows:
        if not isinstance(row, dict):
            continue
        number = str(row.get("number") or "").strip()
        answer = str(row.get("answer") or "").strip()
        if number and answer and re.fullmatch(r"[1-9]\d{0,3}", number):
            lines.append(card_answer_line(number, answer))
    logger.info("火山答题卡重读完成答案行数=%d 耗时=%dms", len(lines), (time.monotonic() - started) * 1000)
    return "\n".join(lines)


def read_question_volcano(image, number, handwriting, collector, service, page_index, subject):
    """用切题路由从原页图中恢复指定印刷题号的一道题。"""
    encoded = service._encode_crop_to_png_bytes(image)
    if not encoded:
        raise ValueError("image_encode_failed")
    cut_result = route_cut_page(
        encoded, cut_type="homework_mark", page_index=page_index, purpose="single_question"
    )
    target = None
    for index, item in enumerate(cut_result.get("questions") or [], 1):
        if str(item.get("number") or index) == str(number):
            target = item
            break
    if target is None:
        raise ValueError("切题未返回目标题")
    if not isinstance(target, dict):
        raise ValueError("invalid_cut_result")

    target.setdefault("page_index", page_index)
    target.setdefault("recognition_provider", cut_result.get("cut_provider"))
    target.setdefault("recognition_route", cut_result.get("cut_route"))
    if cut_result.get("cut_route_reason"):
        target.setdefault("recognition_route_reason", cut_result["cut_route_reason"])
    target.setdefault("global_id", f"volcengine_p{page_index}_q{number}")
    page_text = target.get("_page_text") or ""
    handed_text = target.get("_handed_text") or ""
    target.setdefault("content", page_text)
    target.setdefault("handwriting_text", handed_text)
    target.setdefault("student_answer", volcano._pick_student_answer(target.get("type"), handed_text) if handwriting else "")
    target.setdefault("options", [])
    target.setdefault("page_region", True)
    if not target.get("student_answer") and handwriting:
        target.setdefault("handwriting_status", "unreadable")
        target.setdefault("answer_unconfirmed", True)
    elif target.get("student_answer"):
        target.setdefault("handwriting_status", "ok")
        target.setdefault("handwriting_source", "volcengine:paper_cut_edu")

    crop_dir = service._make_crop_batch_dir(f"{subject}_volcengine")
    position = target.get("position") or {}
    if not all(key in position for key in ("x", "y", "width", "height")):
        bbox = target.get("bbox") or []
        if len(bbox) == 4:
            x1, y1, x2, y2 = (int(value) for value in bbox)
            position = {"x": x1, "y": y1, "width": x2 - x1, "height": y2 - y1}
            target["position"] = position
    if all(key in position for key in ("x", "y", "width", "height")):
        x = max(0, int(position["x"]))
        y = max(0, int(position["y"]))
        right = min(image.shape[1], x + max(1, int(position["width"])))
        bottom = min(image.shape[0], y + max(1, int(position["height"])))
        if right > x and bottom > y:
            crop = image[y:bottom, x:right].copy()
            path = image_crops.question_crop_path(crop_dir, page_index, str(target.get("number") or number))
            if service._imwrite_safe(path, crop):
                target["crop_path"] = str(path)
                target["page_region"] = (x, y, right, bottom)
    volcano._attach_figure_context(image, target, crop_dir, page_index,
                                   cut_result.get("subject_type"), collector)
    volcano._transcribe_missing_options(target, collector)
    return target
