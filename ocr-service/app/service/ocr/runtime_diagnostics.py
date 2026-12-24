"""火山引擎 OCR 链路探针。"""
from datetime import datetime, timezone, timedelta
from time import monotonic

from app.core.logger import logger

CATALOG = {}
ROUTE_PROBES = {"route_volcengine": "volcengine"}


def timestamp():
    return datetime.now(timezone(timedelta(hours=8))).isoformat()


def official_prices():
    return []


def probe(operation):
    if operation not in ROUTE_PROBES:
        raise ValueError("未知 OCR 接口")
    return probe_route(operation, ROUTE_PROBES[operation])


def probe_route(operation, route):
    """用合成卷测试火山切题接口，不执行 Seed 识别与答题卡探测。"""
    import cv2
    import numpy as np
    from PIL import Image, ImageDraw

    started = monotonic()
    report = dict(operation=operation, provider=route, checkedAt=timestamp())
    page = Image.new("RGB", (850, 530), "white")
    draw = ImageDraw.Draw(page)
    for top, line in ((125, "1. Find the sum of 1 and 1."), (220, "A. 1    B. 2    C. 3    D. 4")):
        draw.text((60, top), line, fill="black", font_size=36)
    image = cv2.cvtColor(np.asarray(page), cv2.COLOR_RGB2BGR)
    try:
        from app.service.ocr.volcengine_cut import cut_page as volc_cut_page
        encoded_ok, encoded = cv2.imencode(".png", image)
        if not encoded_ok:
            raise ValueError("测试图编码失败")
        cut_result = volc_cut_page(encoded.tobytes())
        questions = cut_result.get("questions") or []
        if not questions or not any((q.get("_page_text") or "").strip() for q in questions):
            raise ValueError("切题接口未返回可用题目")
        result = dict(report, available=True,
                      message=f"切题接口可用（测试图切出 {len(questions)} 题）",
                      elapsedMs=round((monotonic() - started) * 1000))
        logger.info("OCR 路线探测通过 operation=%s route=%s elapsed_ms=%s",
                    operation, route, result["elapsedMs"])
        return result
    except Exception as error:
        message = str(error) if isinstance(error, ValueError) else f"切题接口不可用：{error}"
        result = dict(report, available=False, message=message[:180],
                      elapsedMs=round((monotonic() - started) * 1000))
        logger.warning("OCR 路线探测失败 operation=%s route=%s elapsed_ms=%s message=%s",
                       operation, route, result["elapsedMs"], result["message"])
        return result
