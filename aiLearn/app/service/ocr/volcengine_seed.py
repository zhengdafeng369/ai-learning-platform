"""火山引擎 Seed 2.1 视觉识别适配器。"""

from __future__ import annotations

import base64
import json
import os
import time
from typing import Any, Dict

import requests

# 复用项目统一的 .env 加载顺序，确保从应用入口和独立脚本启动时行为一致。
import app.core.env  # noqa: F401


BASE_URL = os.getenv("VOLCENGINE_ARK_BASE_URL", "https://ark.cn-beijing.volces.com/api/v3")
MODEL = os.getenv("VOLCENGINE_SEED_MODEL", "")
API_KEY = os.getenv("VOLCENGINE_ARK_API_KEY", "")


def _image_url(image: bytes) -> str:
    return "data:image/png;base64," + base64.b64encode(image).decode("ascii")


def recognize(image: bytes, prompt: str, *, timeout: float = 60, max_attempts: int = 3) -> Dict[str, Any]:
    """调用 Seed 视觉模型并解析 JSON 响应。"""
    if not API_KEY or not MODEL:
        raise RuntimeError("未配置 VOLCENGINE_ARK_API_KEY 或 VOLCENGINE_SEED_MODEL")
    payload = {"model": MODEL, "temperature": 0.1, "max_tokens": 4096,
               "messages": [{"role": "user", "content": [
                   {"type": "text", "text": prompt},
                   {"type": "image_url", "image_url": {"url": _image_url(image)}}]}]}
    response = None
    for attempt in range(max(1, max_attempts)):
        try:
            response = requests.post(f"{BASE_URL.rstrip('/')}/chat/completions",
                                     headers={"Authorization": f"Bearer {API_KEY}", "Content-Type": "application/json"},
                                     json=payload, timeout=timeout)
            if response.status_code not in (408, 425, 429) and response.status_code < 500:
                break
        except requests.RequestException:
            if attempt + 1 >= max_attempts:
                raise
        time.sleep(min(2 ** attempt, 8))
    response.raise_for_status()
    payload = response.json()
    content = payload["choices"][0]["message"]["content"]
    if isinstance(content, list):
        content = "".join(part.get("text", "") for part in content if isinstance(part, dict))
    content = str(content).strip().removeprefix("```json").removesuffix("```").strip()
    return json.loads(content)


def cut_page(original: bytes, candidate_overlay: bytes, *, timeout: float = 60) -> Dict[str, Any]:
    """使用原图和本地候选标注图完成语义校正切题。"""
    if not API_KEY or not MODEL:
        raise RuntimeError("未配置 VOLCENGINE_ARK_API_KEY 或 VOLCENGINE_SEED_MODEL")
    prompt = (
        "我给你两张图，一张是原始试卷图，另一张是本地模型标注候选块的图。"
        "请按题目语义合并或修正候选块，识别跨页题，剔除非题目区域。"
        "严格只返回 JSON，格式为 {\"questions\":[{\"number\":\"1\","
        "\"bbox\":[x1,y1,x2,y2],\"type\":\"选择/填空/解答/实验\","
        "\"cross_page\":false,\"confidence\":0.0}]}。坐标使用原图像素值。"
    )
    return _request([{"type": "text", "text": prompt},
                     {"type": "image_url", "image_url": {"url": _image_url(original)}},
                     {"type": "image_url", "image_url": {"url": _image_url(candidate_overlay)}}], timeout=timeout)


def _request(content: list[dict[str, Any]], *, timeout: float) -> Dict[str, Any]:
    payload = {"model": MODEL, "temperature": 0.1, "max_tokens": 4096,
               "messages": [{"role": "user", "content": content}]}
    response = None
    for attempt in range(3):
        try:
            response = requests.post(f"{BASE_URL.rstrip('/')}/chat/completions",
                                     headers={"Authorization": f"Bearer {API_KEY}", "Content-Type": "application/json"},
                                     json=payload, timeout=timeout)
            if response.status_code not in (408, 425, 429) and response.status_code < 500:
                break
        except requests.RequestException:
            if attempt == 2:
                raise
        time.sleep(min(2 ** attempt, 8))
    response.raise_for_status()
    payload = response.json()
    text = payload["choices"][0]["message"]["content"]
    return json.loads(str(text).strip().removeprefix("```json").removesuffix("```").strip())
