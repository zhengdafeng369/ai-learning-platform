"""Discover public paper candidates from the printed heading and regional source lists."""
import io
import ipaddress
import json
import os
import re
from concurrent.futures import ThreadPoolExecutor
from urllib.parse import urlsplit, urlunsplit
from xml.etree import ElementTree

import requests
from bs4 import BeautifulSoup
from PIL import Image, ImageOps
from urllib3.exceptions import HTTPError

from app.core.logger import logger
from app.service.ocr.provider_diagnostics import network_reason, record_failure
from app.service.ocr.baidu_ocr import analyze
from . import reference_http

OFFICIAL_HOSTS = ("gaokao.neea.edu.cn", "gaokao.eol.cn")
REGIONAL_HOSTS = {
    "河南": ("haeea.cn", "www.haeea.cn", "jyt.henan.gov.cn", "zzedu.net.cn", "www.zzedu.net.cn"),
    "江苏": ("www.jseea.cn", "szteacher.suzhou.edu.cn"),
    "北京": ("www.bjeea.cn",),
    "广东": ("eea.gd.gov.cn",),
    "上海": ("www.shmeea.edu.cn",),
    "浙江": ("www.zjzs.net",),
}
ZXXK_HOST = "www.zxxk.com"
RESOURCE_HOSTS = ("zy.21cnjy.com", "jx.panqjy.cn", "www.51jiaoxi.com")
PUBLIC_HOSTS = tuple(dict.fromkeys((*OFFICIAL_HOSTS, *(host for region in REGIONAL_HOSTS.values() for host in region),
                                   *RESOURCE_HOSTS, ZXXK_HOST)))
DOCUMENT_HOSTS = ("imgs.app.gaokaozhitongche.com", "static-gkcx.gaokao.cn", "img.zzedu.net.cn")
REGIONAL_INDEXES = {"河南": "henan", "江苏": "jiangsu", "北京": "beijing",
                    "广东": "guangdong", "上海": "shanghai", "浙江": "zhejiang"}
_PROVINCE = re.compile(r"北京|天津|上海|重庆|内蒙古|黑龙江|辽宁|吉林|河北|河南|山东|山西|江苏|浙江|安徽|福建|江西|湖北|湖南|广东|广西|海南|四川|贵州|云南|陕西|甘肃|青海|宁夏|新疆|西藏")
_TITLE = re.compile(
    r"(?P<title>(?:20\d{2}[\s年]*(?:[—–~至-]+\s*20\d{2})?[\s学年]*)?"
    r"(?:[\u4e00-\u9fffA-Za-z0-9·（）()—–\-\s]{0,48})"
    r"(?:测评|阶段检测|质量检测|质量调研|月考|联考|期中|期末|模拟考试|模考|中考|高考|入学考试|学业水平考试|全国[ⅠⅡI一二AB12]+卷))")
_IDENTITY = re.compile(r"20\d{2}|中学|学校|实验|附中|届|全国")
_NATIONAL_MATH_TITLE = re.compile(
    r"20\d{2}\s*年\s*(?:普通高等学校招生全国统一考试|高考)\s*(?:数学\s*)?[（(]?"
    r"\s*(?:新高考\s*)?全国\s*[ⅠⅡⅢIV一二三123]+\s*卷(?:[）)])?"
)


def paper_title(heading):
    heading = re.split(r"考试时间|满分|分值|注意事项|第[一二三四]部分", heading, maxsplit=1)[0]
    national_math = _NATIONAL_MATH_TITLE.search(heading[:100])
    if national_math:
        return re.sub(r"\s+", "", national_math[0])
    match = _TITLE.search(heading[:100])
    if not match or not _IDENTITY.search(match["title"]):
        return ""
    return re.sub(r"\s+", "", match["title"]).strip("、。:")


def read_paper_heading(path, collector):
    with Image.open(path) as opened:
        image = ImageOps.exif_transpose(opened)
        top = image.crop((0, 0, image.width, max(1, int(image.height * .17)))).convert("RGB")
        top.thumbnail((1650, 600))
    buffer = io.BytesIO()
    top.save(buffer, "JPEG", quality=90)
    try:
        result = analyze(buffer.getvalue(), collector, words_type="handprint_only")
        rows = result.get("words_result", [])
        title = paper_title(" ".join(item["words"] for item in rows[:8] if item.get("words")))
        if title:
            return title
    except (OSError, ValueError, RuntimeError, requests.RequestException) as error:
        logger.warning("卷头主 OCR 失败 error=%s", type(error).__name__)
    from app.service.ocr.qwen_web import enabled as web_recovery_enabled, request_json

    if not web_recovery_enabled():
        return ""
    import base64

    logger.info("启动千问卷头兜底")
    encoded = "data:image/jpeg;base64," + base64.b64encode(buffer.getvalue()).decode("ascii")
    result = request_json(encoded, '只逐字读出印刷的试卷标题。无标题返回空字符串。返回 JSON {"title":""}。',
                     "vision_paper_heading", collector, 250)
    title = result.get("title") if isinstance(result, dict) else None
    return paper_title(title) if isinstance(title, str) else ""


def local_region(title, upload_ip):
    province = _PROVINCE.search(title or "")
    if province:
        return province[0]
    if upload_ip:
        try:
            addr = ipaddress.ip_address(upload_ip)
            if getattr(addr, "ipv4_mapped", None):
                addr = addr.ipv4_mapped
            configured = json.loads(os.getenv("OCR_REFERENCE_IP_REGIONS", "{}"))
            for network, name in configured.items():
                if name in REGIONAL_HOSTS and addr in ipaddress.ip_network(network, strict=False):
                    return name
        except (ValueError, TypeError, AttributeError):
            pass
    return ""


def login_region_hint(db, user_id, tenant_id):
    """Prefer the uploader's recent region, then a unique institution majority."""
    from sqlalchemy import text
    from sqlalchemy.exc import SQLAlchemyError

    try:
        if user_id:
            recent = db.execute(text("""
                SELECT region FROM t_login_region_day
                WHERE user_id=:user AND region<>'' AND login_day>=CURRENT_DATE - INTERVAL 30 DAY
                ORDER BY last_login_at DESC LIMIT 1
            """), {"user": user_id}).scalar()
            if recent in REGIONAL_HOSTS:
                return recent
        if tenant_id:
            ranked = db.execute(text("""
                SELECT region, COUNT(*) AS users FROM (
                    SELECT region, ROW_NUMBER() OVER (PARTITION BY user_id ORDER BY last_login_at DESC, region) AS latest
                    FROM t_login_region_day
                    WHERE tenant_id=:tenant AND region<>'' AND login_day>=CURRENT_DATE - INTERVAL 30 DAY
                ) ranked WHERE latest=1 GROUP BY region ORDER BY users DESC, region LIMIT 2
            """), {"tenant": tenant_id}).all()
            if ranked and ranked[0].users >= 2 and (len(ranked) == 1 or ranked[0].users > ranked[1].users):
                return ranked[0].region if ranked[0].region in REGIONAL_HOSTS else ""
    except SQLAlchemyError as error:
        logger.warning("登录地区历史未能读取 error=%s", type(error).__name__)
    return ""


def _search_group(title, subject, hosts, *, question=False):
    keywords = f'"{title}" {subject}' if question else f"{title} {subject} 试卷 参考答案"
    query = keywords + " (" + " OR ".join(f"site:{host}" for host in hosts) + ")"
    try:
        with reference_http.get("https://www.bing.com/search", params={"q": query, "format": "rss"},
                          timeout=(3, 5), stream=True, allow_redirects=False) as response:
            if not response.ok:
                record_failure("Bing", "原卷 RSS 检索", status=response.status_code)
                return [], f"http_{response.status_code}"
            body = response.raw.read(350_001, decode_content=True)
        if len(body) > 350_000 or b"<!DOCTYPE" in body or b"<!ENTITY" in body:
            return [], "invalid_feed"
        feed = ElementTree.fromstring(body)
    except (requests.RequestException, HTTPError, ElementTree.ParseError, OSError, ValueError) as error:
        record_failure("Bing", "原卷 RSS 检索", reason=f"{reference_http.failure_code(error)}：{network_reason(error)}")
        return [], reference_http.failure_code(error)
    links = []
    for item in feed.findall("./channel/item/link"):
        target = urlsplit(item.text or "")
        if target.scheme == "https" and target.netloc in (*hosts, *DOCUMENT_HOSTS):
            links.append(urlunsplit((target.scheme, target.netloc, target.path, "", "")))
    return list(dict.fromkeys(links))[:4], "searched" if links else "no_candidates"


def discover_papers(title, subject, region):
    if not title:
        return [], [{"source": "web_search", "result": "missing_exam_name"}]
    groups = [("exam_authorities", (*REGIONAL_HOSTS.get(region, ()), *OFFICIAL_HOSTS[:1])),
              ("public_paper_sites", (*RESOURCE_HOSTS, OFFICIAL_HOSTS[1]))]
    with ThreadPoolExecutor(max_workers=2) as executor:
        results = list(executor.map(lambda group: _search_group(title, subject, group[1]), groups))
    events = [{"source": group[0], "result": status, "candidates": urls}
              for group, (urls, status) in zip(groups, results)]
    indexed, index_status = _regional_index(title, subject, region)
    if index_status:
        events.append({"source": "regional_public_index", "result": index_status, "candidates": indexed})
    return list(dict.fromkeys((*results[0][0], *indexed, *results[1][0]))), events


def discover_question_pages(stems, subject):
    phrases = list(dict.fromkeys(stems))[:4]
    with ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(lambda phrase: _search_group(phrase, subject, RESOURCE_HOSTS, question=True),
                                phrases))
    return list(dict.fromkeys(url for urls, _ in results for url in urls))[:8]

def discover_zxxk_papers(title, subject):
    """Find candidates from an official site search page without entering checkout."""
    if not title:
        return [], "missing_exam_name"
    math_review = subject == "数学" and "2026" in title and ("高考" in title or "全国统一考试" in title)
    if subject != "英语" and not math_review:
        return _search_group(title, subject, (ZXXK_HOST,))

    search_url = ("https://sx.zxxk.com/h/review-year2026-sce420408"
                  if math_review else "https://yy.zxxk.com/h/books/")
    school = re.search(r"^[^\d]{2,24}?(?:中学|学校|附中)", title)
    month = re.search(r"\d{1,2}月", title)
    keywords = title if subject in title else f"{title} {subject}"
    if school and month:
        keywords = f"{school[0]} {month[0]}测评 {subject}"
    try:
        with reference_http.get(search_url, params={"kw": keywords},
                          timeout=(3, 5), stream=True, allow_redirects=False) as response:
            if not response.ok:
                record_failure("学科网", "原卷检索", status=response.status_code)
                return _search_group(title, subject, (ZXXK_HOST,)) if math_review else ([], f"http_{response.status_code}")
            body = response.raw.read(400_001, decode_content=True)
        if len(body) > 400_000:
            return _search_group(title, subject, (ZXXK_HOST,)) if math_review else ([], "page_too_large")
    except (requests.RequestException, HTTPError, OSError) as error:
        record_failure("学科网", "原卷检索", reason=f"{reference_http.failure_code(error)}：{network_reason(error)}")
        return _search_group(title, subject, (ZXXK_HOST,)) if math_review else ([], reference_http.failure_code(error))
    urls = []
    years = re.findall(r"20\d{2}", title)
    grade = re.search(r"(?:高|初)[一二三]", title)
    for link in BeautifulSoup(body, "html.parser").select("a[href]"):
        label = link.get_text(" ", strip=True)
        if (subject not in label or school and school[0] not in label or month and month[0] not in label
                or grade and grade[0] not in label or any(year not in label for year in years)):
            continue
        target = urlsplit(link["href"])
        if target.netloc in ("", ZXXK_HOST) and re.fullmatch(r"/soft/[1-9]\d*\.html", target.path):
            urls.append(f"https://{ZXXK_HOST}{target.path}")
    if math_review and not urls:
        return _search_group(title, subject, (ZXXK_HOST,))
    return list(dict.fromkeys(urls))[:(12 if math_review else 4)], "searched" if urls else "no_candidates"


def _regional_index(title, subject, region):
    slug = REGIONAL_INDEXES.get(region)
    school = re.search(r"^[^\d]{2,24}?(?:中学|学校|附中)", title)
    if not slug or not school or not subject:
        return [], None
    try:
        with reference_http.get(f"https://www.21cnjy.com/city/{slug}/", timeout=(3, 5),
                          stream=True, allow_redirects=False) as response:
            if not response.ok:
                record_failure("21 世纪教育网", "地区索引", status=response.status_code)
                return [], f"http_{response.status_code}"
            body = response.raw.read(400_001, decode_content=True)
        if len(body) > 400_000:
            return [], "page_too_large"
    except (requests.RequestException, HTTPError, OSError) as error:
        record_failure("21 世纪教育网", "地区索引", reason=f"{reference_http.failure_code(error)}：{network_reason(error)}")
        return [], reference_http.failure_code(error)
    urls = []
    month = re.search(r"\d{1,2}月", title)
    for link in BeautifulSoup(body, "html.parser").select("a[href]"):
        label = link.get_text(" ", strip=True)
        if school[0] not in label or subject not in label or month and month[0] not in label:
            continue
        path = urlsplit(link["href"]).path
        match = re.fullmatch(r"/(?:H/\d+/\d+/)?(\d+)(?:\.shtml)?", path)
        if match:
            urls.append(f"https://zy.21cnjy.com/{match[1]}")
    return list(dict.fromkeys(urls))[:4], "searched" if urls else "no_candidates"
