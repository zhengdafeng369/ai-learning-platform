"""Real OCR probes and public pricing from allowlisted provider pages."""
from datetime import datetime, timezone
from io import BytesIO
import json
import re
from threading import Lock
from time import monotonic

import requests
from app.core.http_audit import audited_http
from bs4 import BeautifulSoup
from PIL import Image, ImageDraw

from app.core.config import config
from app.core.logger import logger
from app.service.ocr import baidu_ocr
from app.service.ocr.aliyun_vision.ocr_sdk import build_ocr_client


ALIYUN_PRICE = "https://help.aliyun.com/zh/ocr/product-overview/pay-as-you-go"
BAIDU_PRICE = "https://cloud.baidu.com/product-price/ocr.html"
BAIDU_CUT_PRICE = "https://cloud.baidu.com/support/news?action=detail&id=3259"

CATALOG = {
    "RecognizeEduPaperStructed": ("aliyun", "精细版结构化识别", ALIYUN_PRICE),
    "RecognizeEduPaperCut": ("aliyun", "试卷切题识别", ALIYUN_PRICE),
    "RecognizeAdvanced": ("aliyun", "全文识别高精版", ALIYUN_PRICE),
    "paper_cut_edu": ("baidu", "试卷切题识别", BAIDU_CUT_PRICE),
    "doc_analysis": ("baidu", "试卷分析与识别", BAIDU_PRICE),
    "accurate": ("baidu", "通用文字识别（高精度含位置版）", BAIDU_PRICE),
    "handwriting": ("baidu", "手写文字识别", BAIDU_PRICE),
}
ROUTE_PROBES = {
    "route_baidu": "baidu",
    "route_aliyun": "aliyun",
    "route_volcengine": "volcengine",
    "route_dashscope": "dashscope",
}
_CACHE = {}
_PRICE_LOCK = Lock()
_PRICE_TTL = 300


def timestamp():
    return datetime.now(timezone.utc).isoformat()


def official_prices():
    with _PRICE_LOCK:
        now = monotonic()
        pages = {}
        for url in {entry[2] for entry in CATALOG.values()}:
            cached = _CACHE.get(url)
            if cached and now - cached[0] < _PRICE_TTL:
                pages[url] = cached[1:]
                continue
            try:
                response = audited_http("ocr_diagnostics", requests.get, url, timeout=(3, 6), allow_redirects=False)
                if response.status_code != 200:
                    raise ValueError("price page unavailable")
                page = BeautifulSoup(response.content, "html.parser")
                pages[url] = (page, timestamp(), False)
                _CACHE[url] = (now, *pages[url])
            except (requests.RequestException, ValueError):
                pages[url] = (cached[1], cached[2], True) if cached else (None, None, False)

    result = []
    for operation, (provider, name, url) in CATALOG.items():
        page, fetched, stale = pages[url]
        tiers = price_tiers(page, provider, name) if page else []
        result.append(dict(operation=operation, provider=provider, name=name, source=url,
                           fetchedAt=fetched if tiers else None, stale=stale, tiers=tiers))
    return result


def price_tiers(page, provider, name):
    def cells(row):
        return [re.sub(r"\s+", "", cell.get_text(" ", strip=True)) for cell in row.find_all(["td", "th"])]

    def decimal_cells(values):
        return [value for value in values if re.fullmatch(r"\d+\.\d+", value)]

    for table in page.find_all("table"):
        rows = [cells(row) for row in table.find_all("tr")]
        if provider == "aliyun":
            labels = next(([cell for cell in row if "月调用量" in cell]
                           for row in rows if sum("月调用量" in cell for cell in row) >= 2), [])
            values = next((decimal_cells(row) for row in rows if name in row), [])
            if labels and len(labels) == len(values):
                return [dict(range=label, price=value) for label, value in zip(labels, values)]
        elif rows and any(cell in (f"{name}（元/次）", f"{name}(元/次)") for cell in rows[0]):
            return baidu_price_rows(rows)
    return named_baidu_tiers(page, name, cells) if provider == "baidu" else []


def baidu_price_rows(rows):
    suffix = " 万次/月" if "万次" in rows[0][0] else ""
    return [dict(range=row[0] + suffix, price=row[1]) for row in rows[1:]
            if len(row) == 2 and re.fullmatch(r"\d+\.\d+", row[1])]


def named_baidu_tiers(page, name, cells):
    """The general price table needs its product tab, not its position in the page."""
    state = page.find("script", id="__NEXT_DATA__")
    if not state or not state.string:
        return []
    try:
        data = json.loads(state.string)
    except ValueError:
        return []

    def nodes(value):
        if isinstance(value, dict):
            yield value
            for child in value.values():
                yield from nodes(child)
        elif isinstance(value, list):
            for child in value:
                yield from nodes(child)

    product = next((node for node in nodes(data) if node.get("category") == name), None)
    if not product:
        return []
    paid = next((node for node in nodes(product.get("children", []))
                 if node.get("category") == "按量后付费"), None)
    if not paid:
        return []
    for node in nodes(paid.get("children", [])):
        html = node.get("htmlContent")
        if not isinstance(html, str):
            continue
        for table in BeautifulSoup(html, "html.parser").find_all("table"):
            rows = [cells(row) for row in table.find_all("tr")]
            if rows and len(rows[0]) == 2 and "月调用量" in rows[0][0] and "元/次" in rows[0][1]:
                return baidu_price_rows(rows)
    return []


def sample_image():
    image = Image.new("RGB", (850, 650), "white")
    draw = ImageDraw.Draw(image)
    for y, line in ((55, "MATHEMATICS TEST"), (150, "1. If x + 2 = 5, what is x?"),
                    (215, "A. 1     B. 2     C. 3     D. 4"),
                    (325, "2. Calculate 3 x 4."), (390, "A. 7     B. 10    C. 12    D. 16")):
        draw.text((48, y), line, fill="black", font_size=29)
    output = BytesIO()
    image.save(output, format="JPEG")
    return output.getvalue()


def probe(operation):
    logger.info("OCR 诊断开始 operation=%s", operation)
    if operation in ROUTE_PROBES:
        report = probe_route(operation, ROUTE_PROBES[operation])
        logger.info("OCR 诊断完成 operation=%s available=%s elapsed_ms=%s message=%s",
                    operation, report.get("available"), report.get("elapsedMs"), report.get("message"))
        return report
    if operation == "dashscope_vision":
        report = probe_vision()
        logger.info("OCR 诊断完成 operation=%s available=%s elapsed_ms=%s message=%s",
                    operation, report.get("available"), report.get("elapsedMs"), report.get("message"))
        return report
    provider, name, _ = CATALOG[operation]
    from app.service.ocr.provider_alerts import notify_provider_issue
    started = monotonic()
    result = dict(operation=operation, provider=provider, name=name, checkedAt=timestamp())
    code = None
    try:
        image = sample_image()
        if provider == "baidu":
            if not baidu_ocr.configured():
                notify_provider_issue("baidu_ocr_unavailable")
                return dict(result, available=False, message="百度应用凭证未配置")
            options = {
                "doc_analysis": {"layout_analysis": "true", "recg_formula": "true", "words_type": "handprint_mix"},
                "paper_cut_edu": {"splice_text": "true", "words_type": "handprint_mix"},
            }.get(operation, {})
            response = baidu_ocr.request_ocr(operation, image, None, max_attempts=1, read_timeout=10, **options)
            recognized = bool(response.get("qus_result") or response.get("words_result"))
        else:
            account = config.alibaba_cloud
            if not account.ACCESS_KEY_ID or not account.ACCESS_KEY_SECRET:
                notify_provider_issue("aliyun_ocr_unavailable")
                return dict(result, available=False, message="阿里云 OCR 凭证未配置")
            client, runtime, models = build_ocr_client(account.ACCESS_KEY_ID, account.ACCESS_KEY_SECRET)
            runtime.autoretry = False
            runtime.connect_timeout, runtime.read_timeout = 4000, 10000
            methods = {
                "RecognizeEduPaperStructed": (client.recognize_edu_paper_structed_with_options,
                                             models.RecognizeEduPaperStructedRequest),
                "RecognizeEduPaperCut": (client.recognize_edu_paper_cut_with_options, models.RecognizeEduPaperCutRequest),
                "RecognizeAdvanced": (client.recognize_advanced_with_options, models.RecognizeAdvancedRequest),
            }
            call, request = methods[operation]
            params = {"subject": "Math"} if operation != "RecognizeAdvanced" else {}
            if operation == "RecognizeEduPaperCut":
                params.update(cut_type="question", image_type="scan")
            response = call(request(body=BytesIO(image), **params), runtime)
            payload = response.body.to_map()
            code = payload.get("Code")
            if code and str(code).lower() not in ("200", "success", "ok"):
                raise RuntimeError("provider error")
            recognized = bool(payload.get("Data"))
        if not recognized:
            notify_provider_issue("aliyun_ocr_unavailable" if provider == "aliyun" else "baidu_ocr_unavailable")
        report = dict(result, available=recognized, elapsedMs=round((monotonic()-started)*1000),
                      message="测试图已返回识别内容" if recognized else "接口已响应，测试图未返回识别内容，暂未验证恢复")
        logger.info("OCR 诊断完成 operation=%s available=%s elapsed_ms=%s message=%s",
                    operation, report.get("available"), report.get("elapsedMs"), report.get("message"))
        return report
    except Exception as error:
        code = code or getattr(error, "code", None)
        if provider == "baidu":
            match = re.search(r"错误码 (\d+)", str(error))
            code = match[1] if match else None
        code = str(code) if code and re.fullmatch(r"[a-zA-Z0-9_.-]{1,65}", str(code)) else ""
        if provider == "aliyun" and code == "OcrServiceExpired":
            notify_provider_issue("aliyun_ocr_expired")
            message = "阿里云 OCR 服务已过期（OcrServiceExpired）"
        else:
            notify_provider_issue("aliyun_ocr_unavailable" if provider == "aliyun" else "baidu_ocr_unavailable")
            message = f"接口调用失败（{code}）" if code else "接口调用失败，检查凭证、权限、额度和网络"
        report = dict(result, available=False, message=message, elapsedMs=round((monotonic()-started)*1000))
        logger.warning("OCR 诊断失败 operation=%s available=false elapsed_ms=%s message=%s",
                       operation, report.get("elapsedMs"), message)
        return report

def probe_vision():
    import base64
    from app.service.ocr.ocr_service import OCRService
    from app.service.ocr.aliyun_vision.vision_api import provider_error_code
    from app.service.ocr.provider_alerts import notify_provider_issue

    started = monotonic()
    result = dict(operation="dashscope_vision", provider="aliyun", name="百炼视觉兜底", checkedAt=timestamp())
    client = OCRService._get_aliyun_client()
    if not client.vision_available:
        notify_provider_issue("dashscope_auth")
        return dict(result, available=False, message="百炼凭证未配置")
    try:
        encoded = "data:image/jpeg;base64," + base64.b64encode(sample_image()).decode()
        analysis = client.recognize_and_analyze(encoded)
        if not analysis.get("questions"):
            notify_provider_issue("dashscope_unavailable")
            return dict(result, available=False, message="测试图未识别出题目",
                        elapsedMs=round((monotonic() - started) * 1000))
        return dict(result, available=True, message="已用测试图识别出题目",
                    elapsedMs=round((monotonic() - started) * 1000))
    except Exception as error:
        code = provider_error_code(getattr(error, "response", None))
        if code != "Arrearage":
            notify_provider_issue("dashscope_unavailable")
        message = "百炼账号欠费受限（Arrearage）" if code == "Arrearage" else (
            f"视觉识别调用失败（{code}）" if code else "视觉识别调用失败，检查凭证和服务状态")
        return dict(result, available=False, message=message, elapsedMs=round((monotonic() - started) * 1000))


def probe_route(operation, route):
    """Exercise page placement, scoped transcription and answer-card APIs.

    volcengine 链路只验证切题 API 是否可用，不执行 Seed 识别与答题卡探测。
    """
    import cv2
    import numpy as np

    started = monotonic()
    report = dict(operation=operation, provider=route, checkedAt=timestamp())
    page = Image.new("RGB", (850, 530), "white")
    draw = ImageDraw.Draw(page)
    # Use a single, numbered question to exercise the same geometry and crop checks.
    for top, line in ((125, "1. Find the sum of 1 and 1."), (220, "A. 1    B. 2    C. 3    D. 4")):
        draw.text((60, top), line, fill="black", font_size=36)
    image = cv2.cvtColor(np.asarray(page), cv2.COLOR_RGB2BGR)
    card = Image.new("RGB", (600, 240), "white")
    ImageDraw.Draw(card).text((60, 65), "1. B", fill="black", font_size=60)
    card_image = cv2.cvtColor(np.asarray(card), cv2.COLOR_RGB2BGR)
    try:
        if route == "volcengine":
            # 火山链路只验证切题 API 是否可用（切题 + 题干文本），不跑 Seed 识别和答题卡探测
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
        # 其余链路仍按整条链路验证，才需要加载区域转写与答题卡模块
        from app.service.ocr.independent_routes import recognize_page, recognize_card
        from app.service.ocr.ocr_service import OCRService
        if route == "baidu":
            from app.service.ocr.baidu_grading import recognize_baidu_page
            questions, _ = recognize_baidu_page(image, True, None, OCRService, lambda *_: "probe", 0, grade=True)
        else:
            questions, _ = recognize_page(route, image, "Math", False, None, OCRService, lambda *_: "probe", 0)
        if len(questions) != 1 or questions[0]["number"] != "1" or questions[0].get("review_reason"):
            raise ValueError("测试图未通过题号定位或区域转写")
        if not recognize_card(route, card_image, OCRService, None).strip():
            raise ValueError("未从测试答题卡识别出内容")
        result = dict(report, available=True, message="整页定位、区域转写和答题卡接口均已通过",
                      elapsedMs=round((monotonic() - started) * 1000))
        logger.info("OCR 路线探测通过 operation=%s route=%s elapsed_ms=%s",
                    operation, route, result["elapsedMs"])
        return result
    except Exception as error:
        if route == "aliyun" and getattr(error, "code", None) == "OcrServiceExpired":
            from app.service.ocr.provider_alerts import notify_provider_issue
            notify_provider_issue("aliyun_ocr_expired")
        if isinstance(error, ValueError):
            message = str(error)
        elif route == "volcengine":
            message = f"切题接口不可用：{error}"
        else:
            message = "链路未通过，请检查服务开通、凭证、配额和网络"
        result = dict(report, available=False, message=message[:180],
                      elapsedMs=round((monotonic() - started) * 1000))
        logger.warning("OCR 路线探测失败 operation=%s route=%s elapsed_ms=%s message=%s",
                       operation, route, result["elapsedMs"], result["message"])
        return result
