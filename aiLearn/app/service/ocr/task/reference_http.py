"""HTTP configuration and network diagnostics for public paper sources."""
import os
import socket

import requests
from app.core.http_audit import audited_http


def get(url, **kwargs):
    proxy = os.getenv("OCR_REFERENCE_HTTP_PROXY", "").strip()
    if proxy:
        kwargs["proxies"] = {"http": proxy, "https": proxy}
    return audited_http("paper_reference", requests.get, url, **kwargs)


def failure_code(error):
    pending, seen = [error], set()
    while pending:
        current = pending.pop()
        if id(current) in seen:
            continue
        seen.add(id(current))
        if isinstance(current, socket.gaierror) or type(current).__name__ == "NameResolutionError":
            return "dns_resolution_failed"
        pending.extend(
            cause for cause in (getattr(current, "__cause__", None), getattr(current, "__context__", None),
                                getattr(current, "reason", None), *getattr(current, "args", ()))
            if isinstance(cause, BaseException)
        )
    if isinstance(error, requests.exceptions.ProxyError):
        return "reference_proxy_failed"
    if isinstance(error, requests.exceptions.ConnectTimeout):
        return "connect_timeout"
    if isinstance(error, requests.exceptions.ReadTimeout):
        return "read_timeout"
    return type(error).__name__
