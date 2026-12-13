# app/service/ocr/aliyun_vision/ocr_sdk.py
"""OCR SDK 客户端构建 + 通用手写体识别。"""
import json
from io import BytesIO
from typing import Any, Dict

from app.core.http_audit import audited_http
from app.core.logger import logger
from app.service.ocr.provider_diagnostics import record_failure
from .settings import AliyunSettings


def build_ocr_client(access_key_id: str, access_key_secret: str):
    """构建阿里云 OCR SDK 客户端与 Runtime 配置。"""
    from alibabacloud_ocr_api20210707.client import Client
    from alibabacloud_ocr_api20210707 import models as ocr_models
    from alibabacloud_tea_openapi import models as open_api_models
    from alibabacloud_tea_util import models as util_models

    config = open_api_models.Config(
        access_key_id=access_key_id,
        access_key_secret=access_key_secret,
    )
    config.endpoint = AliyunSettings.OCR_ENDPOINT
    client = Client(config)
    # 仅为 OCR SDK 设置可选代理，让本地网络配置与部署默认值保持独立。
    runtime = util_models.RuntimeOptions(
        https_proxy=AliyunSettings.OCR_HTTPS_PROXY or None,
        connect_timeout=AliyunSettings.CONNECT_TIMEOUT_MS,
        read_timeout=AliyunSettings.READ_TIMEOUT_MS,
        autoretry=True,
        max_attempts=AliyunSettings.MAX_ATTEMPTS,
        max_idle_conns=AliyunSettings.MAX_IDLE_CONNS,
    )
    return client, runtime, ocr_models


def measured_ocr(method, request, runtime, collector, model):
    """按 OCR 接口记录已返回的请求，对未收到回执的请求保留待核状态。"""
    stage = "ocr_api_unknown"
    try:
        result = audited_http("aliyun_ocr:" + model, method, request, runtime)
        stage = "ocr_api"
        return result
    except Exception as error:
        data = getattr(error, "data", None)
        data = data if isinstance(data, dict) else {}
        status = getattr(error, "status_code", None) or data.get("statusCode")
        raise RuntimeError(record_failure("阿里云 OCR", model, status=status,
                                          code=getattr(error, "code", None) or data.get("Code"),
                                          reason=getattr(error, "message", None) or data.get("Message") or type(error).__name__,
                                          request_id=data.get("RequestId"))) from None
    finally:
        if collector is not None:
            collector.add(stage, "ocr:" + model)


def recognize_handwriting(access_key_id: str, access_key_secret: str, image_bytes: bytes,
                          token_collector=None) -> Dict[str, Any]:
    """阿里云手写体识别（RecognizeAdvanced）。"""
    client, runtime, ocr_models = build_ocr_client(access_key_id, access_key_secret)
    request = ocr_models.RecognizeAdvancedRequest()
    request.body = BytesIO(image_bytes)

    try:
        logger.info("调用阿里云手写体文字识别...")
        response = measured_ocr(client.recognize_advanced_with_options, request, runtime,
                                token_collector, "RecognizeAdvanced")
        data = json.loads(response.body.data)
        words = data.get("prism_wordsInfo", [])
        if not words:
            logger.warning("未识别到任何手写内容")
            return {"text": "", "lines": [], "total_lines": 0}

        def _get_y(word_info):
            pos = word_info.get("pos", [])
            if not pos:
                return 0
            first = pos[0]
            if isinstance(first, dict):
                return first.get("y", 0)
            if isinstance(first, (list, tuple)) and len(first) >= 2:
                return first[1]
            return 0

        sorted_words = sorted(words, key=_get_y)
        lines = [
            {
                "text": w.get("word", ""),
                "confidence": w.get("prob", w.get("confidence", 0.99)),
                "box": w.get("pos", []),
                "y": _get_y(w),
            }
            for w in sorted_words
        ]
        full_text = "\n".join(l["text"] for l in lines)
        logger.info("手写体识别完成: %d 行文字", len(lines))
        return {"text": full_text, "lines": lines, "total_lines": len(lines)}
    except Exception as e:
        logger.error("手写体识别失败: %s", type(e).__name__)
        raise