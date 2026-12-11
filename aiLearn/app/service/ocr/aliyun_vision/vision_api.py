# app/service/ocr/aliyun_vision/vision_api.py
"""视觉模型 HTTP 调用 + JSON 解析（底层，不含业务）。"""
import json
import re
from http import HTTPStatus
from typing import Any, Dict

import requests
from app.core.http_audit import audited_http

from app.core.logger import logger
from app.service.ocr.provider_diagnostics import network_reason, record_failure
from app.service.ocr.provider_alerts import notify_provider_issue
from .settings import AliyunSettings


def provider_error_code(response) -> str:
    """Read the provider code without exposing raw response messages."""
    if response is None:
        return ""
    try:
        body = response.json()
        detail = body.get("error", body) if isinstance(body, dict) else {}
        code = detail.get("code", "") if isinstance(detail, dict) else ""
        return code if isinstance(code, str) and re.fullmatch(r"[A-Za-z0-9_.-]{1,64}", code) else ""
    except ValueError:
        return ""


class VisionAccountBlocked(RuntimeError):
    def __init__(self):
        super().__init__("千问兜底被百炼拒绝（Arrearage）。请恢复百炼账户的 API 服务后重跑；已保存的批改结果会保留。")


def call_vision_api(api_key: str, payload: dict, timeout: int,
                    token_collector=None, stage: str = "vision") -> str:
    """POST 到 DashScope 兼容接口，返回模型文本输出。

    token_collector 传入时会把本次调用的 token 用量累加进去（用于 t_token_usage）。
    """
    if getattr(token_collector, "vision_account_blocked", False) is True:
        raise VisionAccountBlocked()
    if "dashscope" in (AliyunSettings.DASHSCOPE_URL or ""):
        payload.setdefault("enable_thinking", False)
    headers = {
        "Authorization": "Bearer %s" % api_key,
        "Content-Type": "application/json",
    }
    endpoint = "%s/chat/completions" % AliyunSettings.DASHSCOPE_URL
    if not api_key or not api_key.strip():
        logger.error(
            "视觉模型调用未发送 | 阶段=%s | 模型=%s | 接口=%s | 原因=未配置 DASHSCOPE_API_KEY",
            stage, payload.get("model"), endpoint,
        )
        raise ValueError("未配置 DASHSCOPE_API_KEY")
    usage_recorded = False
    try:
        resp = audited_http("dashscope_vision", requests.post,
            endpoint,
            json=payload, headers=headers, timeout=timeout,
        )
        resp.raise_for_status()
        result = resp.json()

        if token_collector is not None:
            usage = result.get("usage") or {}
            token_collector.add(
                stage=stage,
                model=payload.get("model", ""),
                prompt_tokens=usage.get("prompt_tokens") or usage.get("input_tokens") or 0,
                completion_tokens=usage.get("completion_tokens") or usage.get("output_tokens") or 0,
                total_tokens=usage.get("total_tokens"),
            )
            usage_recorded = True

        choice = result["choices"][0]
        if choice.get("finish_reason") == "length":
            logger.warning("百炼输出达到长度上限 | 阶段=%s | 模型=%s", stage, payload.get("model"))
            return ""
        return choice["message"]["content"]
    except requests.HTTPError as e:
        status = e.response.status_code if e.response is not None else None
        code = provider_error_code(e.response)
        reason = {
            400: "请求参数或输入格式无效",
            401: "鉴权失败，请检查 DASHSCOPE_API_KEY 是否有效且与接口区域匹配",
            403: "访问被拒绝，请检查账号和模型权限",
            429: "请求被限流或额度不足",
        }.get(status)
        if code == "Arrearage":
            reason = "百炼账号欠费或被限制"
            notify_provider_issue("dashscope_arrearage")
        elif status in (401, 403):
            notify_provider_issue("dashscope_auth")
        elif status == 429 or (status is not None and status >= 500):
            notify_provider_issue("dashscope_unavailable")
        if reason is None:
            try:
                reason = HTTPStatus(status).phrase
            except ValueError:
                reason = "上游返回无法识别的 HTTP 状态"
        logger.error(
            "视觉模型 HTTP 失败 | 阶段=%s | 模型=%s | 接口=%s | HTTP=%s | 服务商代码=%s | 原因=%s",
            stage, payload.get("model"), endpoint, status, code or "-", reason,
        )
        if code == "Arrearage":
            if token_collector is not None:
                token_collector.vision_account_blocked = True
            raise VisionAccountBlocked() from e
        raise
    except Exception as e:
        if isinstance(e, (requests.Timeout, requests.ConnectionError)):
            notify_provider_issue("dashscope_unavailable")
        record_failure("百炼", stage, reason=network_reason(e))
        raise
    finally:
        if token_collector is not None and not usage_recorded:
            token_collector.add(stage=stage, model=payload.get("model", ""))


def parse_json_response(content: str) -> Dict[str, Any]:
    """从模型输出中提取 JSON（容忍 markdown 包裹、LaTeX 反斜杠）。"""
    if not content:
        return {"questions": [], "total_questions": 0}
    text = content.strip()
    if text.startswith("```"):
        text = re.sub(r"^```(?:json)?\s*", "", text)
        text = re.sub(r"\s*```$", "", text)

    def _try_load(s):
        try:
            return json.loads(s)
        except json.JSONDecodeError:
            fixed = re.sub(r'\\(?!["\\/bfnrtu])', r"\\\\", s)
            try:
                return json.loads(fixed)
            except json.JSONDecodeError:
                return None

    result = _try_load(text)
    if result is not None:
        return result
    match = re.search(r"\{.*\}", text, re.DOTALL)
    if match:
        result = _try_load(match.group(0))
        if result is not None:
            return result
    logger.warning("无法解析视觉模型返回的 JSON，返回空结果")
    logger.debug("原始返回片段: %s", text[:500])
    return {"questions": [], "total_questions": 0}
