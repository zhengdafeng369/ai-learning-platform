"""Download one verified Zxxk edition using a dedicated, logged-in Chrome session."""
import argparse
from decimal import Decimal
import fcntl
from io import BytesIO
import json
import os
from pathlib import Path
import re
import shutil
from tempfile import TemporaryDirectory
from time import monotonic
from urllib.parse import urlsplit
from zipfile import ZipFile

from app.service.ocr.task.zxxk_versions import edition_url

PAYMENT_HOST = "paycenter.zxxk.com"


def checkout_quote(body, method):
    selected = re.search(r"支付方式[：:]\s*(VIP会员下载券|储值(?:余额)?)", body)
    if not selected or not selected[1].startswith(method):
        raise ValueError("结算页未确认选中的支付方式")
    if method == "VIP会员下载券":
        coupons = re.search(r"消耗\s*(\d+)\s*张", body)
        if not coupons:
            raise ValueError("结算页未显示扣券数量")
        return Decimal(0), int(coupons[1])
    amounts = set(re.findall(r"(?:实付|应付|扣除|消耗)(?:金额|储值)?[：:\s]*[¥￥]?\s*(\d+(?:\.\d{1,2})?)\s*元", body))
    if len(amounts) != 1:
        raise ValueError("结算页未显示唯一明确的储值扣款金额")
    return Decimal(amounts.pop()), 0


def checkout_frame(page):
    until = monotonic() + 6
    while monotonic() < until:
        for frame in page.frames:
            if urlsplit(frame.url).hostname == PAYMENT_HOST and frame.get_by_text("确认", exact=True).count():
                return frame
        page.wait_for_timeout(100)
    raise RuntimeError("未找到学科网支付确认窗口")


def archive_documents(bundle_path, destination):
    """Whitelist both document roles and formats. Never extract arbitrary ZIP paths."""
    with ZipFile(bundle_path) as bundle:
        documents = {}
        for item in bundle.infolist():
            name = item.filename
            if not item.flag_bits & 0x800:
                try:
                    name = name.encode("cp437").decode("gb18030")
                except UnicodeError:
                    pass
            match = re.match(r"【(试卷|原卷|答案|参考答案)】.*\.(docx|pdf)$", Path(name).name, re.I)
            if not match or not 0 < item.file_size <= 12_000_000:
                continue
            role = "paper" if match[1] in ("试卷", "原卷") else "answers"
            if role in documents:
                raise ValueError("同一类型有多个附件，无法自动归档")
            data = bundle.read(item)
            extension = match[2].lower()
            if extension == "docx":
                with ZipFile(BytesIO(data)) as document:
                    if "word/document.xml" not in document.namelist():
                        raise ValueError("附件 DOCX 无正文")
            elif not data.startswith(b"%PDF-"):
                raise ValueError("附件 PDF 文件头无效")
            documents[role] = (extension, data)
    if documents.keys() != {"paper", "answers"}:
        raise ValueError("下载包未核验到独立试卷和答案")
    for role, (extension, data) in documents.items():
        temporary = destination / f".{role}.{extension}.tmp"
        temporary.write_bytes(data)
        os.replace(temporary, destination / f"{role}.{extension}")


def execute(args, folder, record):
    from playwright.sync_api import sync_playwright

    with TemporaryDirectory(dir=folder) as staging, sync_playwright() as playwright:
        browser = playwright.chromium.connect_over_cdp(args.cdp, timeout=5000)
        context = browser.contexts[0]
        page = next((page for page in context.pages if page.url.split("?")[0] == args.url), None)
        if page is None:
            page = context.new_page()
            page.goto(args.url, wait_until="domcontentloaded", timeout=9000)

        method = "VIP会员下载券" if args.method == "coupon" else "储值"
        frame = next((frame for frame in page.frames if urlsplit(frame.url).hostname == PAYMENT_HOST
                      and frame.get_by_text("确认", exact=True).count()), None)
        if frame is not None:
            page.reload(wait_until="domcontentloaded", timeout=9000)
        label = r"免费下载" if args.method == "coupon" else r"下载"
        page.locator(".member-operation button.download:visible").filter(has_text=re.compile(label)).first.click(timeout=5000)
        frame = checkout_frame(page)
        body = frame.locator("body").inner_text(timeout=2500)
        if args.title not in body:
            raise ValueError("结算单标题与已核验资源不一致")
        if not re.search(r"支付方式[：:]\s*" + re.escape(method), body):
            frame.get_by_text(method, exact=True).filter(visible=True).first.click(timeout=2500)
            body = frame.locator("body").inner_text(timeout=2500)
        cash, coupons = checkout_quote(body, method)
        if cash > args.max_cash or coupons > args.max_coupons:
            raise ValueError("结算报价超过本次额度")
        print(f"结算报价：储值 {cash} 元，VIP 下载券 {coupons} 张", flush=True)
        if not args.confirm:
            return

        session = browser.new_browser_cdp_session()
        session.send("Browser.setDownloadBehavior", {"behavior": "allow", "downloadPath": staging})
        # Persist the attempt before clicking. An interrupted or ambiguous attempt must be reconciled.
        payload = {"resource": args.url, "state": "submitted", "method": args.method,
                   "quoted_cash_cny": str(cash), "quoted_coupons": coupons}
        with record.open("x", encoding="utf-8") as file:
            json.dump(payload, file, ensure_ascii=False)
            file.flush()
            os.fsync(file.fileno())
        try:
            frame.get_by_text("确认", exact=True).filter(visible=True).click(timeout=4000)
            until = monotonic() + 25
            while monotonic() < until:
                files = [path for path in Path(staging).iterdir() if path.suffix.lower() == ".zip"]
                if files:
                    saved = folder / "download.zip"
                    shutil.copyfile(files[0], saved)
                    archive_documents(saved, folder)
                    payload["state"] = "downloaded"
                    temp = record.with_suffix(".tmp")
                    temp.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
                    os.replace(temp, record)
                    print(f"原卷和答案已归档到 {folder}")
                    return
                # The payment result may replace the root page or open another tab.
                active = next((tab for tab in context.pages if not tab.is_closed()), None)
                if active is None:
                    break
                active.wait_for_timeout(150)
            raise RuntimeError("未收到完整下载包，先核对订单和用券/储值记录")
        finally:
            session.send("Browser.setDownloadBehavior", {"behavior": "default"})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("url")
    parser.add_argument("--title", required=True, help="已核验的页面卷名，用于确认结算对象")
    parser.add_argument("--archive", type=Path, required=True)
    parser.add_argument("--cdp", default="http://127.0.0.1:9236")
    parser.add_argument("--method", choices=("coupon", "balance"), default="coupon")
    parser.add_argument("--max-cash", type=Decimal, default=Decimal("0"))
    parser.add_argument("--max-coupons", type=int, default=1)
    parser.add_argument("--confirm", action="store_true")
    args = parser.parse_args()
    if edition_url("", args.url) != args.url or not args.title.strip():
        parser.error("请提供标准学科网资源链接和已核验卷名")
    cdp = urlsplit(args.cdp)
    if cdp.scheme != "http" or cdp.hostname not in ("127.0.0.1", "localhost") or cdp.username:
        parser.error("控制接口必须是本机专用 Chrome")
    if not args.max_cash.is_finite() or args.max_cash < 0 or args.max_coupons < 0:
        parser.error("额度必须是非负有限值")
    folder = args.archive.expanduser().resolve() / Path(urlsplit(args.url).path).stem
    record = folder / "checkout.json"
    folder.mkdir(parents=True, exist_ok=True)
    if any(folder.glob("paper.*")) and any(folder.glob("answers.*")):
        print(f"已有原卷及答案：{folder}")
        return
    lock_dir = Path.home() / ".ailearn"
    lock_dir.mkdir(mode=0o700, exist_ok=True)
    with (lock_dir / f"zxxk-checkout-{cdp.port or 80}.lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            parser.error("专用浏览器正在处理另一个结算任务")
        if record.exists():
            parser.error("已有结算尝试，请先核对下载和账单记录")
        execute(args, folder, record)


if __name__ == "__main__":
    main()
