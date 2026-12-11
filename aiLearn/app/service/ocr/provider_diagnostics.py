"""Record upstream failure metadata without dumping requests or responses."""
import re
from http import HTTPStatus

import requests

from app.core.logger import logger


def safe_field(value):
    if not isinstance(value, (str, int)):
        return "-"
    value = " ".join(str(value).split())
    value = re.sub(r"https?://[^\s]+", "[URL]", value)
    value = re.sub(r"(?i)\b(authorization|bearer|access[_ -]?token|api[_ -]?key|client[_ -]?secret|password)\b\s*[:=]?\s*[^\s,;]+",
                   r"\1 [已省略]", value)
    return re.sub(r"[A-Za-z0-9_+/=-]{32,}", "[已省略]", value)[:240] or "-"


def network_reason(error):
    if isinstance(error, requests.Timeout):
        return "请求超时"
    if isinstance(error, requests.ConnectionError):
        return "连接上游失败"
    if isinstance(error, requests.RequestException):
        return f"网络请求失败（{type(error).__name__}）"
    return "响应不是有效 JSON 或结构不符合接口约定"


def http_reason(status):
    try:
        return HTTPStatus(status).phrase
    except (ValueError, TypeError):
        return "上游拒绝请求或未说明原因"


def record_failure(provider, operation, *, status=None, code=None, reason=None, request_id=None):
    status_text = status if status is not None else "-"
    code_text = safe_field(code)
    reason_text = safe_field(reason or (http_reason(status) if isinstance(status, int) and status >= 400
                                        else "上游未提供具体原因"))
    if (str(status) in ("401", "403")
            or re.search(r"access[\s_-]*denied|forbidden|permission[\s_-]*denied", f"{code_text} {reason_text}", re.I)):
        reason_text = f"上游拒绝访问。请管理员检查 {provider} 的登录或接口权限。上游说明：{reason_text}"
    logger.warning("上游调用失败 provider=%s operation=%s http=%s code=%s reason=%s request_id=%s",
                   provider, operation, status_text, code_text, reason_text, safe_field(request_id))
    return f"{provider} {operation} 失败（HTTP {status_text}，错误码 {code_text}，原因 {reason_text}）"


def baidu_failure(operation, response, data):
    return record_failure("百度", operation, status=response.status_code,
                          code=data.get("error_code") or data.get("error"),
                          reason=data.get("error_msg") or data.get("error_description"),
                          request_id=data.get("log_id"))
