"""健壮的 LLM JSON 解析工具。

DeepSeek 等大模型返回的"JSON"经常带噪声：
- ```json ... ``` markdown 代码块包裹
- 前后带说明文字（"好的，以下是结果："）
- 被 max_tokens 截断的半截 JSON
- 带原始换行/tab 控制字符

统一在本模块里解析，避免各调用点各自写脆弱的 re.sub + json.loads。
"""

from __future__ import annotations

import json
import logging
import re
from typing import Any, Optional

logger = logging.getLogger("ailearn")


def parse_loose_json(text: Optional[str], *, context: str = "") -> Optional[Any]:
    """尽力把 LLM 返回的文本解析为 JSON 对象/数组。

    处理顺序：
    1. 去掉 markdown 代码块（```json ... ```）
    2. 提取第一个 {...} 或 [...] 完整片段
    3. 清理控制字符后尝试解析
    4. 解析失败时返回 None（不抛异常），调用方决定兜底策略

    返回解析后的 Python 对象（dict/list），失败返回 None。
    """
    if not text:
        return None

    raw = text.strip()

    # 1) 去掉 markdown 代码块
    cleaned = re.sub(r"^\s*```(?:json|JSON)?\s*", "", raw)
    cleaned = re.sub(r"\s*```\s*$", "", cleaned)
    cleaned = cleaned.strip()

    # 2) 直接尝试解析（最干净的路径）
    try:
        return json.loads(cleaned)
    except (json.JSONDecodeError, ValueError):
        pass

    # 3) 提取第一个完整 JSON 对象/数组
    extracted = _extract_balanced_fragment(cleaned)
    if extracted:
        try:
            return json.loads(extracted)
        except (json.JSONDecodeError, ValueError):
            # 4) 清理控制字符（换行、tab 等未转义字符在字符串里会让 json 失败）
            sanitized = _sanitize_control_chars(extracted)
            try:
                return json.loads(sanitized)
            except (json.JSONDecodeError, ValueError) as e:
                logger.warning("LLM JSON 解析失败 [%s]: %s, head=%r", context, e, extracted[:200])

    # 5) 最后尝试：被截断的 JSON（结尾缺 }）— 补全后解析
    patched = _try_patch_truncated(cleaned)
    if patched:
        try:
            return json.loads(patched)
        except (json.JSONDecodeError, ValueError):
            pass

    return None


def _extract_balanced_fragment(text: str) -> Optional[str]:
    """找到文本中第一个平衡的 {...} 或 [...] 片段。"""
    for open_ch, close_ch in (("{", "}"), ("[", "]")):
        start = text.find(open_ch)
        if start < 0:
            continue
        depth = 0
        in_string = False
        escape = False
        for i in range(start, len(text)):
            ch = text[i]
            if escape:
                escape = False
                continue
            if ch == "\\":
                escape = True
                continue
            if ch == '"':
                in_string = not in_string
                continue
            if in_string:
                continue
            if ch == open_ch:
                depth += 1
            elif ch == close_ch:
                depth -= 1
                if depth == 0:
                    return text[start:i + 1]
    return None


def _sanitize_control_chars(text: str) -> str:
    """移除 JSON 字符串值里未转义的控制字符（换行、tab）。"""
    # 在字符串值内部的 \n \t 直接替换为转义形式
    # 简单做法：把未在引号内的换行去掉，引号内的换行替换为 \\n
    result = []
    in_string = False
    escape = False
    for ch in text:
        if escape:
            result.append(ch)
            escape = False
            continue
        if ch == "\\":
            result.append(ch)
            escape = True
            continue
        if ch == '"':
            in_string = not in_string
            result.append(ch)
            continue
        if in_string:
            if ch == "\n":
                result.append("\\n")
                continue
            if ch == "\t":
                result.append("\\t")
                continue
            if ch == "\r":
                result.append("\\r")
                continue
        result.append(ch)
    return "".join(result)


def _try_patch_truncated(text: str) -> Optional[str]:
    """尝试补全被 max_tokens 截断的 JSON（补齐结尾的 } 或 ]）。"""
    # 找到最深层未闭合的括号
    depth_stack = []
    in_string = False
    escape = False
    for ch in text:
        if escape:
            escape = False
            continue
        if ch == "\\":
            escape = True
            continue
        if ch == '"':
            in_string = not in_string
            continue
        if in_string:
            continue
        if ch in "{[":
            depth_stack.append("}" if ch == "{" else "]")
        elif ch in "}]":
            if depth_stack:
                depth_stack.pop()

    if not depth_stack:
        return None  # 没有未闭合的括号，不是截断问题

    # 如果末尾在字符串里，先闭合字符串
    patched = text.rstrip()
    if in_string:
        patched += '"'

    # 补齐括号
    patched += "".join(reversed(depth_stack))
    return patched
