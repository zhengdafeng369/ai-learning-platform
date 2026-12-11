"""Read public edition metadata for the Zxxk download fallback."""

import re
from decimal import Decimal, InvalidOperation
from urllib.parse import urljoin, urlsplit


_EDITIONS = {"文字版", "图片版", "原卷版", "试题版", "答案版", "含答案版",
             "解析版", "精品解析版", "参考答案", "试题及答案"}
_PRICE = re.compile(r"[¥￥]\s*(\d+(?:\.\d{1,2})?)\s*(?:元\s*)?(?:原价)?下载")


def edition_url(base, link):
    target = urlsplit(urljoin(base, link))
    if (target.scheme == "https" and target.netloc == "www.zxxk.com"
            and re.fullmatch(r"/soft/\d+\.html", target.path)):
        return f"https://www.zxxk.com{target.path}"
    return None


def read_edition(soup, url):
    related = []
    for link in soup.find_all("a", href=True):
        if link.get_text(strip=True) in _EDITIONS:
            sibling = edition_url(url, link["href"])
            if sibling and sibling != url and sibling not in related:
                related.append(sibling)

    text = " ".join(soup.stripped_strings)
    title = soup.h1.get_text(" ", strip=True) if soup.h1 else ""
    attachment_names = {
        element.get_text(" ", strip=True) for element in soup.find_all(["a", "li", "span", "div"])
        if re.fullmatch(r".{1,180}\.(?:docx?|pdf|zip)", element.get_text(" ", strip=True), re.I)
    }
    has_paper_attachment = any(re.search(r"(?:原卷版|试题卷|试题版)[）)]?\.", name) for name in attachment_names)
    has_answer_attachment = any(re.search(r"(?:答案(?:版)?|解析(?:版)?)[）)]?\.", name) for name in attachment_names)
    combined_label = bool(re.search(r"含\s*(?:参考)?答案|试题\s*(?:及|和|与|[+＋])\s*(?:参考)?答案", title))
    combined_badge = any(re.fullmatch(r"含\s*(?:参考)?答案(?:解析)?", label) for label in soup.stripped_strings)
    question_only = bool(re.search(r"无答案|仅答案|[（(]答案版[）)]$", title))
    includes_both = (has_paper_attachment and has_answer_attachment
                     or not question_only and (combined_label or combined_badge))

    # A multi-attachment resource can charge for files individually. Only use a
    # displayed package price or a single explicitly priced download.
    prices = {Decimal(value) for value in _PRICE.findall(text)}
    has_free_download = any(label == "免费下载" for label in soup.stripped_strings)
    multiple_attachments = bool(re.search(r"共\s*(?:[2-9]|\d{2,})\s*份附件", text))
    explicit_package_prices = {
        Decimal(value) for value in re.findall(
            r"[¥￥]\s*(\d+(?:\.\d{1,2})?)\s*(?:元\s*)?(?:原价)?下载全部附件", text)
    }
    if multiple_attachments:
        price = next(iter(explicit_package_prices)) if len(explicit_package_prices) == 1 else None
    elif len(prices) == 1 and not has_free_download:
        price = next(iter(prices))
    else:
        price = Decimal(0) if has_free_download and not prices else None

    return {"related": related, "includes_both": includes_both, "price": price,
            "attachment_count": len(attachment_names),
            "member_free_label": has_free_download and any("VIP会员下载券" in label for label in soup.stripped_strings),
            "analysis": bool(re.search(r"解析", title)) or any(
                re.fullmatch(r"含\s*(?:参考)?答案解析", label) for label in soup.stripped_strings
            )}


def cheapest_edition(editions, *, max_cash=None, max_coupons=None):
    if max_cash is not None and max_coupons is not None:
        return _cheapest_confirmed_download(editions, max_cash=max_cash, max_coupons=max_coupons)
    eligible = (
        (url, edition) for url, edition in editions.items()
        if edition["verified"] and edition["includes_both"] and edition["price"] is not None
    )
    return min(eligible, key=lambda item: (item[1]["price"], item[1]["analysis"], item[0]), default=None)


def _cheapest_confirmed_download(editions, *, max_cash, max_coupons):
    """Rank live, complete checkout quotes. Public prices cannot authorize a download."""
    eligible = []
    for url, edition in editions.items():
        quote = edition.get("checkout_quote") or {}
        if (not edition.get("verified") or not edition.get("includes_both")
                or quote.get("resource_url") != url or quote.get("covers_original_and_key") is not True):
            continue
        try:
            cash = Decimal(str(quote["cash_cny"]))
        except (InvalidOperation, KeyError, ValueError):
            continue
        coupons = quote.get("coupons")
        if (not cash.is_finite() or cash < 0 or cash > max_cash or cash.as_tuple().exponent < -2
                or type(coupons) is not int or not 0 <= coupons <= max_coupons):
            continue
        eligible.append((cash, coupons, bool(edition.get("analysis")), url, edition))
    if not eligible:
        return None
    _, _, _, url, edition = min(eligible, key=lambda candidate: candidate[:4])
    return url, edition
