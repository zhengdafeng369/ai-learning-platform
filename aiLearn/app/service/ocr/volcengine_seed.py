"""火山引擎 Seed 2.1 视觉识别适配器。"""

from __future__ import annotations

import base64
import json
import logging
import os
import time
from typing import Any, Dict

import cv2
import numpy as np
import requests

# 复用项目统一的 .env 加载顺序，确保从应用入口和独立脚本启动时行为一致。
import app.core.env  # noqa: F401

logger = logging.getLogger("ailearn")

BASE_URL = os.getenv("VOLCENGINE_ARK_BASE_URL", "https://ark.cn-beijing.volces.com/api/v3")
MODEL = os.getenv("VOLCENGINE_SEED_MODEL", "")
API_KEY = os.getenv("VOLCENGINE_ARK_API_KEY", "")
# 方向 B fallback：主深度推理模型切题超时/reset 时，自动换快速模型
# 注意：当前账号仅开通 pro，turbo/lite 需先在方舟控制台开通才能 fallback 生效
FALLBACK_MODEL = os.getenv("VOLCENGINE_SEED_FALLBACK_MODEL", "doubao-seed-2-1-turbo-260628")

# ============================================================
# 图片压缩参数（单一来源：所有发给 Seed 的图片都过这里）
# 目的：避免高分试卷原图经 PNG 无损编码后请求体过大、单图 token 超限，
# 导致火山网关 Connection reset。1600px + JPEG q80 对切题/转写足够。
# ============================================================
IMAGE_MAX_SIDE = 1600      # 最长边像素，超过才缩放
IMAGE_JPEG_QUALITY = 80    # JPEG 质量（0-100）
# 切题用更激进压缩：减少模型"看"的像素量 → 推理更快 → 争取在网关时限内完成
CUT_PAGE_IMAGE_MAX_SIDE = 1000


def _image_url(image: bytes, *, max_side: int = IMAGE_MAX_SIDE,
               quality: int = IMAGE_JPEG_QUALITY) -> str:
    """把任意图片 bytes 统一压缩为 JPEG 后转 data URL。

    解码失败时回退到原逻辑（PNG 原样 base64），保证小图探测等旧路径不受影响。
    """
    try:
        array = np.frombuffer(image, dtype=np.uint8)
        decoded = cv2.imdecode(array, cv2.IMREAD_COLOR)
        if decoded is None:
            raise ValueError("decode_failed")
        h, w = decoded.shape[:2]
        longest = max(w, h)
        if longest > max_side:
            scale = max_side / longest
            decoded = cv2.resize(decoded, (int(w * scale), int(h * scale)),
                                interpolation=cv2.INTER_AREA)
        ok, encoded = cv2.imencode(".jpg", decoded, [int(cv2.IMWRITE_JPEG_QUALITY), quality])
        if not ok:
            raise ValueError("encode_failed")
        return "data:image/jpeg;base64," + base64.b64encode(encoded.tobytes()).decode("ascii")
    except Exception:
        # 回退：保持旧行为，避免压缩逻辑引入新故障
        return "data:image/png;base64," + base64.b64encode(image).decode("ascii")


def recognize(image: bytes, prompt: str, *, timeout: float = 60, max_attempts: int = 3) -> Dict[str, Any]:
    """调用 Seed 视觉模型并解析 JSON 响应。

    注意：必须用流式（stream=True）+ 关深度思考（reasoning_effort=minimal）。
    doubao-seed-2-1-pro 默认 reasoning_effort=high，切题/转写这类判断任务会反复推演
    几千 token 思考链，耗时从 10s 飙到 380s；设 minimal 后实测 9s 完成且切题质量不变。
    """
    if not API_KEY or not MODEL:
        raise RuntimeError("未配置 VOLCENGINE_ARK_API_KEY 或 VOLCENGINE_SEED_MODEL")
    payload = {"model": MODEL, "temperature": 0.1, "max_tokens": 4096, "stream": True,
               "reasoning_effort": "minimal",
               "messages": [{"role": "user", "content": [
                   {"type": "text", "text": prompt},
                   {"type": "image_url", "image_url": {"url": _image_url(image)}}]}]}
    content = ""
    headers = {"Authorization": f"Bearer {API_KEY}", "Content-Type": "application/json"}
    for attempt in range(max(1, max_attempts)):
        try:
            content = _stream_chat(f"{BASE_URL.rstrip('/')}/chat/completions",
                                   headers, payload, timeout=timeout)
            break
        except requests.RequestException:
            if attempt + 1 >= max_attempts:
                raise
        time.sleep(min(2 ** attempt, 8))
    content = str(content).strip().removeprefix("```json").removesuffix("```").strip()
    return json.loads(content)


def _stream_chat(url: str, headers: dict, payload: dict, *, timeout: float) -> str:
    """以 SSE 流式方式调用 chat/completions，拼接最终正文（不含推理过程）。"""
    final_parts = []
    with requests.post(url, headers=headers, json=payload, stream=True, timeout=timeout) as resp:
        if resp.status_code not in (408, 425, 429) and resp.status_code >= 500:
            # 服务端错误直接抛出，交由上层重试
            resp.raise_for_status()
        if resp.status_code >= 400:
            # 4xx 非限流错误不重试，直接抛
            resp.raise_for_status()
        for raw in resp.iter_lines(decode_unicode=True):
            if not raw:
                continue
            line = raw.strip()
            if not line.startswith("data:"):
                continue
            data = line[len("data:"):].strip()
            if data == "[DONE]":
                break
            try:
                chunk = json.loads(data)
            except json.JSONDecodeError:
                continue
            for choice in chunk.get("choices", []):
                delta = choice.get("delta") or {}
                # 只取最终正文（content），跳过 reasoning_content（模型推理过程）
                text = delta.get("content")
                if text:
                    final_parts.append(text)
    return "".join(final_parts)


def cut_page(original: bytes, *, timeout: float = 400) -> Dict[str, Any]:
    """对原图直接做语义切题。

    策略（A→B 自动 fallback）：
      A 主模型 + 激进压缩图（1000px）+ 简化切题 prompt + 流式，实测约 380s 完成；
      B 若 A 被网关 reset/超时，自动换快速模型 FALLBACK_MODEL 重切（需账号已开通）。
    doubao-seed-2-1-pro 不支持单请求多图输入（双图会被 Connection reset），故只传原图。
    """
    if not API_KEY or not MODEL:
        raise RuntimeError("未配置 VOLCENGINE_ARK_API_KEY 或 VOLCENGINE_SEED_MODEL")
    prompt = (
        "你是一个试卷题目切分模型。请识别试卷图像中所有独立题目的边界，并按题目顺序切分。"
        "要求："
        "1. 严格只输出 JSON，不要输出 Markdown、代码块、解释、注释或任何多余文字。"
        "2. 坐标必须使用原图像素整数，原点为图像左上角，格式为 [x1, y1, x2, y2]。"
        "3. bbox 需紧贴题目的完整外框，包含题干、选项、配图、表格、子问题、答题区域等该题全部内容。"
        "4. 一道题下的多个小问不要拆分成多道题；只有出现独立题号时才作为新题目。"
        "5. type 只能取以下值之一：\"选择\"\"填空\"\"解答\"\"实验\"。"
        "6. cross-page 仅在同一题目明显跨越两个页面或两张图像时设为 true；同一图像内分栏不算跨页。"
        "7. confidence 为 0.0 到 1.0 之间的浮点数，表示该题识别结果的置信度。"
        "8. 题目按题号升序排列；题号无法识别时，按从上到下、从左到右的阅读顺序排列。"
        "9. 如果没有识别到题目，输出 {\"questions\":[]}。"
        "输出格式必须为：{\"questions\":[{\"number\":\"1\",\"bbox\":[x1,y1,x2,y2],\"type\":\"选择\",\"cross_page\":false,\"confidence\":0.0}]}"
    )
    # 方向 A：主深度模型 + 1000px 压缩图
    content = [{"type": "text", "text": prompt},
               {"type": "image_url", "image_url": {"url": _image_url(original, max_side=CUT_PAGE_IMAGE_MAX_SIDE)}}]
    try:
        return _stream_request(content, model=MODEL, timeout=timeout)
    except requests.RequestException as e:
        # 方向 B：主模型被网关 reset/超时，自动降级到快速模型
        logger.warning("切题主模型 %s 失败(%s)，降级到快速模型 %s", MODEL, type(e).__name__, FALLBACK_MODEL)
        return _stream_request(content, model=FALLBACK_MODEL, timeout=timeout)


def _stream_request(content: list, *, model: str, timeout: float) -> Dict[str, Any]:
    """以 SSE 流式方式调用 chat/completions，拼接最终正文并解析 JSON。"""
    payload = {"model": model, "temperature": 0.1, "max_tokens": 4096, "stream": True,
               "reasoning_effort": "minimal",
               "messages": [{"role": "user", "content": content}]}
    headers = {"Authorization": f"Bearer {API_KEY}", "Content-Type": "application/json"}
    final_parts = []
    with requests.post(f"{BASE_URL.rstrip('/')}/chat/completions",
                       headers=headers, json=payload, stream=True, timeout=timeout) as resp:
        resp.raise_for_status()
        for raw in resp.iter_lines(decode_unicode=True):
            if not raw:
                continue
            line = raw.strip()
            if not line.startswith("data:"):
                continue
            data = line[len("data:"):].strip()
            if data == "[DONE]":
                break
            try:
                chunk = json.loads(data)
            except json.JSONDecodeError:
                continue
            for choice in chunk.get("choices", []):
                delta = choice.get("delta") or {}
                text = delta.get("content")  # 只取最终正文，跳过 reasoning_content
                if text:
                    final_parts.append(text)
    text = "".join(final_parts).strip().removeprefix("```json").removesuffix("```").strip()
    return json.loads(text)
