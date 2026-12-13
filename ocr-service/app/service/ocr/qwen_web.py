"""Use the public Qwen chat UI through a dedicated, user-signed-in browser."""
import base64
import json
import os
import re
import threading
import time
from tempfile import TemporaryDirectory
from pathlib import Path
from urllib.parse import urlsplit
from uuid import uuid4

from app.core.logger import logger
from app.service.ocr.provider_diagnostics import record_failure

_HOME = "https://www.qianwen.com/"
_LOCK = threading.Lock()
_DECODER = json.JSONDecoder()


class QwenWebUnavailable(RuntimeError):
    """The browser recovery path could not obtain a trustworthy transcription."""

    def __init__(self, message, *, blocking=True):
        super().__init__(message)
        self.blocking = blocking


def enabled():
    return os.getenv("OCR_QWEN_WEB_ENABLED", "true").strip().lower() == "true"


def _result(text, request_id):
    # A unique envelope prevents a previous message or the prompt echo being accepted.
    window = text[-180_000:]
    for match in re.finditer(r'\{\s*"request_id"\s*:', window):
        try:
            value, _ = _DECODER.raw_decode(window, match.start())
        except ValueError:
            continue
        if (isinstance(value, dict) and value.get("request_id") == request_id
                and isinstance(value.get("result"), dict) and value["result"]):
            return value["result"]
    return None


def _browser_endpoint():
    endpoint = os.getenv("OCR_QWEN_WEB_CDP_URL", "http://127.0.0.1:9222")
    url = urlsplit(endpoint)
    if (url.scheme != "http" or url.hostname not in ("localhost", "127.0.0.1", "::1")
            or url.username or url.password or not url.port or url.path not in ("", "/")
            or url.query or url.fragment):
        raise QwenWebUnavailable("千问网页版浏览器地址无效，须使用本机专用浏览器")
    return endpoint


def _browser_read(image_path, prompt, request_id):
    try:
        from playwright.sync_api import Error, sync_playwright
    except ImportError as error:
        raise QwenWebUnavailable("千问网页版自动化依赖未安装") from error
    endpoint = _browser_endpoint()
    timeout = max(15, min(180, int(os.getenv("OCR_QWEN_WEB_TIMEOUT_SECONDS", "75"))))
    with sync_playwright() as playwright:
        try:
            browser = playwright.chromium.connect_over_cdp(endpoint, timeout=3500)
            context = browser.contexts[0] if browser.contexts else None
            if context is None:
                raise QwenWebUnavailable("千问网页版没有可用的浏览器会话")
            page = context.new_page()
        except Error as error:
            raise QwenWebUnavailable("千问网页版浏览器未连接，请打开专用浏览器并确认登录") from error
        failed_step = "打开对话页"
        try:
            page.set_default_timeout(8000)
            navigation = page.goto(_HOME, wait_until="domcontentloaded", timeout=15000)
            status = navigation.status if navigation is not None else None
            if status in (401, 403):
                record_failure("千问网页版", "打开对话页", status=status, reason="网页拒绝当前会话访问")
                raise QwenWebUnavailable(
                    f"千问网页拒绝访问（HTTP {status}）。请管理员在专用浏览器打开千问，"
                    "确认能登录并进入对话，然后重新批改。"
                )
            if status is not None and status >= 400:
                record_failure("千问网页版", "打开对话页", status=status)
                raise QwenWebUnavailable(
                    f"千问网页打开失败（HTTP {status}）。请管理员确认专用浏览器能打开千问后再重新批改。",
                    blocking=False,
                )
            composer_selector = os.getenv("OCR_QWEN_WEB_INPUT_SELECTOR", "textarea:visible, [contenteditable='true']:visible")
            composer = page.locator(composer_selector).first
            try:
                composer.wait_for()
            except Error as error:
                if re.search(r"\baccess\s+denied\b", page.title(), re.I):
                    raise QwenWebUnavailable(
                        "千问网页拒绝访问。请管理员在专用浏览器确认能登录并进入千问对话，然后重新批改。"
                    ) from error
                raise QwenWebUnavailable("千问网页版未找到可用对话框，请确认登录或网页布局") from error
            # Only attach data after successfully opening the intended HTTPS site.
            current = urlsplit(page.url)
            if current.scheme != "https" or current.hostname not in ("www.qianwen.com", "qianwen.com"):
                raise QwenWebUnavailable("千问网页版要求登录，请在专用浏览器完成登录")
            file_selector = os.getenv("OCR_QWEN_WEB_FILE_SELECTOR") or (
                "input[type='file'][accept*='image'], input[type='file'][accept*='.png'], "
                "input[type='file'][accept*='.jpg'], input[type='file']:not([accept])"
            )
            upload = page.locator(file_selector).first
            try:
                if upload.count():
                    upload.set_input_files(str(image_path), timeout=5000)
                else:
                    entry_selector = os.getenv("OCR_QWEN_WEB_UPLOAD_SELECTOR")
                    entry = (page.locator(entry_selector).first if entry_selector else page.get_by_role(
                        "button", name=re.compile("上传|附件|添加文件|添加图片")).first)
                    option_selector = os.getenv("OCR_QWEN_WEB_UPLOAD_OPTION_SELECTOR")
                    option = (page.locator(option_selector).first if option_selector else page.get_by_text(
                        re.compile(r"^(?:上传图片|本地上传|从本地上传|上传文件|上传图片或文件)$")).last)
                    # The attachment button may open a menu before it opens the file chooser.
                    with page.expect_file_chooser(timeout=6500) as chooser:
                        entry.click(timeout=2500)
                        if option_selector:
                            option.click(timeout=2000)
                        else:
                            entry_element = entry.element_handle(timeout=500)
                            menu_deadline = time.monotonic() + 1.5
                            while time.monotonic() < menu_deadline:
                                if option.is_visible() and option.evaluate(
                                        "(item, entry) => item !== entry && !entry?.contains(item)", entry_element):
                                    option.click(timeout=2000)
                                    break
                                page.wait_for_timeout(150)
                    chooser.value.set_files(str(image_path), timeout=5000)
            except Error as error:
                raise QwenWebUnavailable(
                    "千问网页未能选中试卷图片。请检查附件入口、上传菜单或文件选择框。"
                ) from error
            attachment_selector = os.getenv("OCR_QWEN_WEB_ATTACHMENT_SELECTOR")
            if attachment_selector:
                try:
                    page.locator(attachment_selector).first.wait_for(timeout=8000)
                except Error as error:
                    raise QwenWebUnavailable("千问网页已选图，但未出现附件预览。", blocking=False) from error
            failed_step = "填写识别请求"
            composer.fill(
                prompt + "\n仅根据本次附图识别，不要解题。严格输出单个 JSON 对象，"
                "第一项为 request_id，第二项 result 为上面要求的 JSON 对象。"
                f'格式：{{"request_id":"{request_id}","result":{{}}}}。'
            )
            failed_step = "发送识别请求"
            send_selector = os.getenv("OCR_QWEN_WEB_SEND_SELECTOR")
            send = (page.locator(send_selector).first if send_selector else
                    page.get_by_role("button", name=re.compile(r"^(?:发送消息|发送|Send message|Send)$", re.I)).first)
            try:
                # Playwright waits for the send control to be enabled, including while the attachment uploads.
                send.click(timeout=12000)
            except Error as error:
                raise QwenWebUnavailable(
                    "千问网页未能提交识别请求。发送按钮未就绪，请检查图片上传和输入框。"
                ) from error
            failed_step = "确认消息已发送"
            try:
                page.wait_for_function("""({ marker }) => {
                    const draft = document.querySelectorAll('textarea, [contenteditable="true"]');
                    return document.body.innerText.includes(marker) &&
                      !Array.from(draft).some(element =>
                        (element.value || element.textContent || '').includes(marker));
                }""", arg={"marker": request_id}, timeout=10000)
            except Error as error:
                raise QwenWebUnavailable(
                    "已点击千问发送按钮，但未确认识别请求进入对话。", blocking=False
                ) from error
            logger.info("千问网页确认识别请求已发送")
            failed_step = "读取千问回复"
            response_selector = os.getenv("OCR_QWEN_WEB_RESPONSE_SELECTOR", "body")
            deadline = time.monotonic() + timeout
            # 作用：只记录读取范围与输出长度，保留请求标识校验。
            # 目的：定位网页读取超时，避免把回复原文和作答写入日志。
            text_length = None
            while time.monotonic() < deadline:
                response = page.locator(response_selector).last
                if response.count():
                    response_text = response.inner_text(timeout=3000)
                    text_length = len(response_text)
                    result = _result(response_text, request_id)
                    if result is not None:
                        return result
                page.wait_for_timeout(750)
            logger.warning("千问回复等待结束 request_id=%s timeout_s=%d observed_chars=%s scope=%s",
                           request_id, timeout, text_length, "page" if response_selector == "body" else "configured")
            raise QwenWebUnavailable("千问网页版未返回可核验 JSON，请检查网页输出", blocking=False)
        except Error as error:
            raise QwenWebUnavailable(f"千问网页版失败环节：{failed_step}。", blocking=False) from error
        finally:
            try:
                page.close()
            except Error:
                pass


def request_json(image, prompt, stage, collector, _limit):
    if not enabled():
        raise QwenWebUnavailable("千问网页版兜底已关闭")
    blocked = getattr(collector, "qwen_web_blocker", None)
    if isinstance(blocked, str) and blocked:
        raise QwenWebUnavailable(blocked)
    if not _LOCK.acquire(timeout=180):
        message = "千问网页版并发队列等待超时"
        if collector is not None:
            collector.qwen_web_error = message
        raise QwenWebUnavailable(message)
    try:
        blocked = getattr(collector, "qwen_web_blocker", None)
        if isinstance(blocked, str) and blocked:
            raise QwenWebUnavailable(blocked)
        marker = uuid4().hex
        try:
            if not image or "," not in image:
                raise ValueError("无法编码千问网页版识别所需图片")
            header, encoded = image.split(",", 1)
            if header not in ("data:image/png;base64", "data:image/jpeg;base64", "data:image/jpg;base64"):
                raise ValueError("unsupported_image")
            with TemporaryDirectory(prefix="ailearn-qwen-web-") as directory:
                path = Path(directory) / ("page.png" if "png" in header else "page.jpg")
                path.write_bytes(base64.b64decode(encoded, validate=True))
                logger.info("启动千问网页版兜底 stage=%s", stage)
                result = _browser_read(path, prompt, marker)
            if collector is not None:
                collector.add("qwen_web:" + stage, "qwen-web")
            logger.info("千问网页版兜底已返回结构化结果 stage=%s", stage)
            return result
        except QwenWebUnavailable as error:
            if collector is not None:
                collector.qwen_web_error = str(error)
                if error.blocking:
                    collector.qwen_web_blocker = str(error)
            record_failure("千问网页版", stage, reason=str(error))
            raise
    finally:
        _LOCK.release()
