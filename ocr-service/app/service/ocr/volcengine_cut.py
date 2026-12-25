"""火山引擎切题API适配器。

按PDF文档 EduQuestionCut 实现：
- 只做切题 + OCR（题干、手写、坐标）
- 不做评判（标准答案、对错交给DeepSeek）
- 一次调用 = 一页图片，返回该页所有切题结果

与作业批改API的区别：
- 切题API不返回 solution（解析）和 answer_results（对错）
- 切题API返回 cut_results[]，每题含 cut_points/question_type/ocr_result
"""

from __future__ import annotations

import base64
import json
import logging
import os
import random
import re
import time
from typing import Any, Dict, List

import requests

import cv2
import numpy as np

import app.core.env  # noqa: F401

logger = logging.getLogger("ailearn")

# 切题API支持两种鉴权：API Key 接入（open.feedcoopapi.com）与 Access Key 接入
# （AK/SK 签名，TOP 网关 mercury.volcengineapi.com）。两者同时配置时优先 AK/SK。
CUT_API_KEY = os.getenv("VOLCENGINE_HOMEWORK_API_KEY", "") or os.getenv("VOLCENGINE_CUT_API_KEY", "")
ACCESS_KEY = os.getenv("VOLCENGINE_ACCESS_KEY", "")
SECRET_KEY = os.getenv("VOLCENGINE_SECRET_KEY", "")
TOP_REGION = os.getenv("VOLCENGINE_REGION", "cn-north-1")
CUT_BOT_ID = os.getenv("VOLCENGINE_HOMEWORK_BOT_ID", "")
CUT_URL = "https://open.feedcoopapi.com/agent_api/agent/edu_question/cut"
TOP_HOST = "mercury.volcengineapi.com"
TOP_ACTION = "EduQuestionCut"
TOP_VERSION = "2026-01-01"
TOP_SERVICE = "ask_echo"

# 学科映射：PDF枚举 0=未知, 1=语文, 2=数学, 3=英语, 4=物理, 5=化学, 6=历史, 7=地理, 8=生物, 9=政治
SUBJECT_MAP = {
    "1": "JHighSchool_Chinese", "2": "JHighSchool_Math", "3": "JHighSchool_English",
    "4": "JHighSchool_Physics", "5": "JHighSchool_Chemistry", "6": "JHighSchool_History",
    "7": "JHighSchool_Geography", "8": "JHighSchool_Biology", "9": "JHighSchool_Politics",
}

# 题型映射：PDF枚举 1=选择题, 2=填空题, 3=判断题, 4=解答题, 5=计算题, 6=口算题,
#          7=竖式计算题, 8=脱式计算题, 9=代数式化简题, 10=解方程, 11=解方程组, 12=其他
TYPE_MAP = {
    "0": "未知", "1": "选择", "2": "填空", "3": "判断", "4": "解答",
    "5": "计算", "6": "口算", "7": "竖式计算", "8": "脱式计算",
    "9": "代数式化简", "10": "解方程", "11": "解方程组", "12": "其他",
}


def _headers() -> Dict[str, str]:
    return {
        "Authorization": f"Bearer {CUT_API_KEY}",
        "Content-Type": "application/json",
        "ServiceName": "ask_echo",
    }


def _top_request(body: bytes) -> tuple:
    """按火山引擎 V4 签名规范构造 TOP 网关请求（Access Key 接入）。

    签名覆盖 host/content-type/x-content-sha256/x-date；ServiceName 是业务路由头，
    不参与签名，网关按 Authorization 中的 SignedHeaders 还原并校验。
    """
    import datetime
    import hashlib
    import hmac

    now = datetime.datetime.now(datetime.timezone.utc)
    x_date = now.strftime("%Y%m%dT%H%M%SZ")
    date = now.strftime("%Y%m%d")
    payload_hash = hashlib.sha256(body).hexdigest()
    headers = {
        "Content-Type": "application/json",
        "Host": TOP_HOST,
        "X-Content-Sha256": payload_hash,
        "X-Date": x_date,
    }
    signed = sorted(name.lower() for name in headers)
    by_lower = {name.lower(): value for name, value in headers.items()}
    canonical_headers = "".join(f"{name}:{by_lower[name].strip()}\n" for name in signed)
    query = f"Action={TOP_ACTION}&Version={TOP_VERSION}"
    canonical_request = "\n".join([
        "POST", "/", query, canonical_headers, ";".join(signed), payload_hash,
    ])
    scope = f"{date}/{TOP_REGION}/{TOP_SERVICE}/request"
    string_to_sign = "\n".join([
        "HMAC-SHA256", x_date, scope,
        hashlib.sha256(canonical_request.encode("utf-8")).hexdigest(),
    ])

    def _sign(key: bytes, message: str) -> bytes:
        return hmac.new(key, message.encode("utf-8"), hashlib.sha256).digest()

    k_date = _sign(SECRET_KEY.encode("utf-8"), date)
    k_region = _sign(k_date, TOP_REGION)
    k_service = _sign(k_region, TOP_SERVICE)
    k_signing = _sign(k_service, "request")
    signature = hmac.new(k_signing, string_to_sign.encode("utf-8"), hashlib.sha256).hexdigest()
    headers["Authorization"] = (
        f"HMAC-SHA256 Credential={ACCESS_KEY}/{scope}, "
        f"SignedHeaders={';'.join(signed)}, Signature={signature}"
    )
    headers["ServiceName"] = TOP_SERVICE
    return f"https://{TOP_HOST}?{query}", headers


class TruncatedResponseError(Exception):
    """响应体在传输中被截断（Content-Length 与实际长度不一致）。"""


def _is_html_or_error_page(raw: bytes) -> bool:
    """判断响应是不是网关错误页 / HTML 跳转（不应重试）。"""
    if not raw:
        return False
    head = raw[:200].lstrip().lower()
    return (
        head.startswith(b"<!doctype") or head.startswith(b"<html")
        or head.startswith(b"<?xml") or head.startswith(b"<!")
    )


def _parse_cut_response(resp: requests.Response) -> Dict[str, Any]:
    """两段式解析：先校验完整性，再判定是否非JSON错误页，最后解析JSON。"""
    raw = resp.content or b""

    # 1) Content-Length 校验：明确判定"真截断"
    expected = resp.headers.get("Content-Length")
    if expected is not None:
        try:
            expected_int = int(expected)
            if len(raw) != expected_int:
                raise TruncatedResponseError(
                    f"body truncated: got {len(raw)}/{expected_int} bytes"
                )
        except ValueError:
            pass  # Content-Length 不是数字，忽略（可能是 chunked）

    # 2) HTML / 错误页：不应重试，是 4xx 或网关问题
    if _is_html_or_error_page(raw):
        snippet = raw[:300].decode("utf-8", errors="replace")
        raise RuntimeError(f"切题API返回非JSON错误页 (http={resp.status_code}): {snippet}")

    # 3) 尝试解析 JSON
    try:
        body = resp.json()
    except ValueError as json_err:
        # Content-Length 一致但仍解析失败 → 服务端返回了非法 JSON（不是截断）
        snippet = raw[:300].decode("utf-8", errors="replace") if raw else ""
        if expected is not None and len(raw) == int(expected):
            # body 完整但不是合法 JSON → 非截断错误，不应重试
            raise RuntimeError(
                f"切题API返回非法JSON (http={resp.status_code}, body完整={len(raw)}B): {snippet}"
            ) from json_err
        # 没有 Content-Length 但解析失败 → 可能是截断，抛 TruncatedResponseError 让上层重试
        raise TruncatedResponseError(f"body 无法解析为JSON: {snippet}") from json_err

    if body.get("ResponseMetadata", {}).get("Error"):
        err = body["ResponseMetadata"]["Error"]
        code = err.get("Code", "")
        # 4xx 不重试（参数错、鉴权失败）；5xx 可重试
        if 400 <= resp.status_code < 500:
            raise RuntimeError(f"切题API客户端错误: {code} {err.get('Message')}")
    return body


def _encode_jpeg(image: bytes, quality: int = 92) -> bytes:
    """把入参图片统一转成 JPEG 再送切题API。

    送 PNG 的 base64 体积约为 JPEG 的 2.3 倍（实测单页 2066KB vs 906KB），
    文档推荐单图 ≤500KB，体积过大会显著拉长上传时间、提高断连与超时概率。
    这里只换编码，不缩放、不裁剪，保证 cut_points 与后续本地裁剪
    用的是同一像素坐标系。
    """
    array = np.frombuffer(image, dtype=np.uint8)
    decoded = cv2.imdecode(array, cv2.IMREAD_COLOR)
    if decoded is None:
        return image
    ok, buf = cv2.imencode(".jpg", decoded, [cv2.IMWRITE_JPEG_QUALITY, quality])
    return buf.tobytes() if ok else image


def _image_size(image: bytes) -> tuple:
    """返回 (宽, 高)，解码失败返回空元组。"""
    array = np.frombuffer(image, dtype=np.uint8)
    decoded = cv2.imdecode(array, cv2.IMREAD_COLOR)
    if decoded is None:
        return ()
    height, width = decoded.shape[:2]
    return width, height


def cut_page(image: bytes, *, cut_type: str = "homework_mark", timeout: float = 60, max_retries: int = 2) -> Dict[str, Any]:
    """调切题API，返回一页的切题结果。

    切题API是幂等读（同图同结果，无副作用），可安全重试。

    返回：
    {
        "questions": [{number, bbox, type, _page_text, _handed_text, ...}],
        "subject_type": int,
        "department_type": int,
        "orientation": int,
        "dewarp_strength": float,
        "image_width": int,
        "image_height": int,
    }
    """
    if ACCESS_KEY and SECRET_KEY:
        use_top = True
    elif CUT_API_KEY:
        use_top = False
    else:
        raise RuntimeError("未配置火山切题凭证：需 VOLCENGINE_ACCESS_KEY+VOLCENGINE_SECRET_KEY 或 VOLCENGINE_HOMEWORK_API_KEY")
    if not CUT_BOT_ID:
        raise RuntimeError("未配置 VOLCENGINE_HOMEWORK_BOT_ID")

    jpeg = _encode_jpeg(image)
    data_url = "data:image/jpeg;base64," + base64.b64encode(jpeg).decode("ascii")
    payload = {
        "bot_id": CUT_BOT_ID,
        "image_base64": data_url,
        "cut_type": cut_type,
        # 显式关闭两项默认开启的预处理：cut_points 基于预处理后的图，
        # 而本地裁剪用的是送进去的这张原图。一旦矫正/转向生效，
        # 坐标会整体偏移，切出来的图错位且不会报错。
        "enable_image_dewarp": False,
        "enable_orientation_classification": False,
    }
    logger.info("切题API请求 image=%dx%d jpeg=%dKB auth=%s",
                *(_image_size(jpeg) or (0, 0)), len(jpeg) // 1024, "aksk" if use_top else "apikey")

    last_error = None
    for attempt in range(max_retries + 1):
        try:
            if use_top:
                # 每次尝试重新签名，避免重试时 X-Date 过期
                body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
                url, headers = _top_request(body)
                resp = requests.post(url, headers=headers, data=body, timeout=timeout)
            else:
                resp = requests.post(CUT_URL, headers=_headers(), json=payload, timeout=timeout)
            body = _parse_cut_response(resp)
            result = body.get("Result") or {}

            if not result:
                raise RuntimeError(f"切题API返回空: {json.dumps(body, ensure_ascii=False)[:200]}")

            return _convert_cut_result(result, jpeg)

        except (requests.ConnectionError, requests.Timeout, TruncatedResponseError) as e:
            # 只对"请求未到达"或"真截断"重试
            last_error = e
            if attempt < max_retries:
                # 指数退避 + 抖动：1.5s, 3.0s, 4.5s (+随机0~0.5s)
                backoff = 1.5 * (attempt + 1) + random.random() * 0.5
                logger.warning("切题API可重试异常，第 %d/%d 次重试 (%.1fs): %s",
                               attempt + 1, max_retries + 1, backoff, e)
                time.sleep(backoff)
            else:
                raise
    raise last_error


def _clean_latex_boundaries(text: str) -> str:
    """清洗切题API返回的 page_text 中的 LaTeX 边界问题。

    切题API常把相邻的两个行内公式直接拼接：`$...$$...$`，中间的 `$$` 会被
    前端 MathJax/KaTeX 误判为块级公式 `$$...$$` 的开始，导致整个公式串断裂。

    规则：在 `$$` 中（前一个 `$` 是行内公式结尾、后一个 `$` 是行内公式开头）
    插入空格分隔，避免被误判为块级公式。
    """
    if not text:
        return text
    # 把 `$$` 中"前面是公式内容结尾、后面是公式内容开头"的情况插入空格
    # 简单规则：如果 $$ 前面不是空白也不是公式开始符，且 $$ 后面也不是空白，加空格
    # 例：`$H_2S(g)$$K_1S(s)$` → `$H_2S(g)$ $K_1S(s)$`
    result = []
    i = 0
    while i < len(text):
        if text[i:i+2] == "$$":
            prev_char = text[i-1] if i > 0 else ""
            next_char = text[i+2] if i+2 < len(text) else ""
            # 前一个字符是公式内容（非空白、非$），后一个字符也是公式内容（非空白、非$）
            # 说明是两个行内公式拼接，插入空格
            if prev_char and prev_char not in " \t\n$" and next_char and next_char not in " \t\n$":
                result.append("$ $")
                i += 2
                continue
        result.append(text[i])
        i += 1
    return "".join(result)


# 图表标注碎片：坐标轴标签词
_CHART_AXIS_LABELS = {
    "速率", "温度", "时间", "压强", "浓度", "转化率", "百分含量",
    "体积分数", "物质的量", "百分率", "正反应", "逆反应", "生成物",
    "反应物", "平衡", "速率v正", "速率v逆", "v正", "v逆",
}


# 选项行：A. / B．/ C、/ D：开头，必须保留
_OPTION_LINE = re.compile(r"^[A-H]\s*[.．、:：]")


def _strip_chart_artifacts(text: str) -> str:
    """从切题API的 page_text 中剥离图表标注碎片。

    切题API把题目区域内所有可见文字都 OCR 进 page_text，包括：
    - 图表坐标轴标签（"温度"、"时间"、"压强"）
    - 图表数字刻度（"100.00"、"500°C"）
    - 孤立的选项字母行（"A"、"B"、"C"、"D"）
    - 单独成行的短公式标签（"$T_{1}$"、"$p_{2}$"）

    ⚠️ 只做逐行过滤，不再"遇到第一个 () / ？ 就截断后续所有行"：
    选择题的 A/B/C/D 选项、判断题的 (1)(2) 小问恰好都排在 () 后面，
    截断会把它们整段丢掉，导致下游拿到"没有选项的选择题"。
    """
    if not text:
        return text

    cleaned = []
    for line in text.split("\n"):
        stripped = line.strip()
        if stripped and _OPTION_LINE.match(stripped):
            cleaned.append(line)
            continue
        if _is_chart_fragment(stripped):
            continue
        cleaned.append(line)
    return "\n".join(cleaned).strip()


def _is_chart_fragment(line: str) -> bool:
    """判断一行是否是图表标注碎片（应从正文剥离）。"""
    if not line:
        return True

    s = line.strip()

    # 纯数字行（如 "100.00"、"500"、"1 000"）
    if re.match(r"^[\d\s.,/%-]+$", s):
        return True

    # 纯坐标轴标签词
    if s in _CHART_AXIS_LABELS:
        return True

    # 单个字母行（A/B/C/D 但不是选项开头 "A. xxx"）
    if re.match(r"^[A-H]$", s):
        return True

    # 单独成行的短公式（如 "$T_{1}$"、"$p_{2}$"、"$K^{2}$"）
    # 但排除包含中文/选项内容的公式行
    if re.match(r"^\$[^$\n]{1,30}\$$", s) and not re.search(r"[\u4e00-\u9fff]", s):
        return True

    # 纯下划线/填空符行
    if re.match(r"^[_\s]+$", s):
        return True

    return False


def _line_texts(lines: Any) -> List[str]:
    """提取 OcrLineResult 列表里的 line_text（文档字段名，兼容旧的 text）。"""
    texts = []
    for line in lines or []:
        if not isinstance(line, dict):
            continue
        value = line.get("line_text") or line.get("text") or ""
        value = str(value).strip()
        if value:
            texts.append(value)
    return texts


def _convert_cut_result(data: Dict[str, Any], image: bytes) -> Dict[str, Any]:
    """把 cut_results 转成项目内部格式。"""
    size = _image_size(image)
    img_w, img_h = size if len(size) == 2 else (1000, 1000)

    cut_results = data.get("cut_results") or []
    questions = []
    for cr in cut_results:
        pts = cr.get("cut_points") or []
        if len(pts) < 4:
            continue

        xs = [float(p.get("x", 0)) for p in pts]
        ys = [float(p.get("y", 0)) for p in pts]
        x1, y1, x2, y2 = int(min(xs)), int(min(ys)), int(max(xs)), int(max(ys))
        if x2 > img_w or y2 > img_h or x1 < 0 or y1 < 0:
            # 坐标越界说明 cut_points 与送进去的图不是同一坐标系，
            # 静默裁剪只会切出错位的图，必须留痕便于排查
            logger.warning("切题坐标越界 bbox=(%d,%d,%d,%d) 图片=%dx%d，将按边界裁剪",
                           x1, y1, x2, y2, img_w, img_h)

        ocr_result = cr.get("ocr_result") or {}
        page_text = ocr_result.get("page_text", "") or ""
        page_text = _clean_latex_boundaries(page_text)
        page_text = _strip_chart_artifacts(page_text)

        # 从 page_text 开头解析题号
        qno_match = re.match(r"^\s*(\d+)[.、．]", page_text)
        qno = int(qno_match.group(1)) if qno_match else len(questions) + 1

        # 学生手写答案：文档 ocr_result.handed_lines 是手写逐行结果，
        # 卷面直接作答的场景（无独立答题卡）只能从这里取。
        handed_text = "\n".join(_line_texts(ocr_result.get("handed_lines")))

        questions.append({
            "number": qno,
            "bbox": [x1, y1, x2, y2],
            "type": TYPE_MAP.get(str(cr.get("question_type", "0")), "其他"),
            "confidence": 1.0,
            "_page_text": page_text,
            "_handed_text": handed_text,
            "figures": _figure_regions(cr.get("figure_detection_result")),
        })

    logger.info("切题API返回 %d 题 (subject_type=%s, department_type=%s, orientation=%s, dewarp=%s)",
                len(questions), data.get("subject_type"), data.get("department_type"),
                data.get("orientation"), data.get("dewarp_strength"))

    return {
        "questions": questions,
        "subject_type": data.get("subject_type"),
        "department_type": data.get("department_type"),
        "orientation": data.get("orientation", 0),
        "dewarp_strength": data.get("dewarp_strength"),
        "image_width": img_w,
        "image_height": img_h,
    }


# ClassName 枚举：0其他/1表格/2流程图/3化学式/4坐标图/5柱状图/6数轴/
# 7几何图形/8电路图/9竖式/10饼图/11背景
FIGURE_CLASS_MAP = {
    "0": "其他", "1": "表格", "2": "流程图", "3": "化学式", "4": "坐标图",
    "5": "柱状图", "6": "数轴", "7": "几何图形", "8": "电路图", "9": "竖式",
    "10": "饼图", "11": "背景",
}

# 表格的单元格文字已在 page_text 里，背景是整页底图，这两类做图形描述没有收益
FIGURE_SKIP_CLASSES = {"背景"}


def _figure_regions(figure_results) -> List[Dict[str, Any]]:
    """把 figure_detection_result 转成待裁剪的图形区域。

    切题API只给图形类别和置信度，没有图内语义；下游按坐标裁出图形区域，
    再交给视觉模型描述，图表题才不会因为"看不到图"被判无法作答。
    """
    regions = []
    for item in figure_results or []:
        if not isinstance(item, dict):
            continue
        pts = item.get("figure_points") or []
        if len(pts) < 4:
            continue
        xs = [float(p.get("x", 0)) for p in pts]
        ys = [float(p.get("y", 0)) for p in pts]
        class_name = FIGURE_CLASS_MAP.get(str(item.get("class_name", "0")), "其他")
        if class_name in FIGURE_SKIP_CLASSES:
            continue
        try:
            score = float(item.get("score") or 0)
        except (TypeError, ValueError):
            score = 0.0
        if score < 0.5:
            # 低置信度图形区域裁出来多半是噪声，不进入图形描述
            continue
        regions.append({
            "class_name": class_name,
            "score": score,
            "bbox": [int(min(xs)), int(min(ys)), int(max(xs)), int(max(ys))],
        })
    return regions
