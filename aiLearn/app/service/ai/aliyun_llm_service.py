# pylint: skip-file
# ↑ 项目统一：跳过静态检查

"""
阿里云大语言模型服务模块
=====================
集成阿里云 DashScope（通义千问）文本生成 API。

【用途】
- OCR 识别结果的文本纠错与语义增强
- 作为复杂 OCR 场景的兜底后处理

【依赖】
- requests（HTTP 调用，无需额外安装 DashScope SDK）

【配置】
API Key 从以下两个来源之一读取（优先级从高到低）：
1. 环境变量 `DASHSCOPE_API_KEY`
2. 项目 config 中的 `config.alibaba_cloud.DASHSCOPE_API_KEY`

设置方式：
    export DASHSCOPE_API_KEY="sk-xxxxxx"

【官方文档】
https://help.aliyun.com/zh/model-studio/
"""

# ============================================================
# 标准库导入
# ============================================================
import time
from typing import Any, Dict, Optional

# ============================================================
# 第三方库导入
# ============================================================
import requests
from app.core.http_audit import audited_http

# ============================================================
# 项目内部导入
# ============================================================
from app.core.config import config
from app.core.logger import logger

# ============================================================
# 配置（统一从 app.core.config 读取，值在 .env 中维护）
# ============================================================
# DashScope 原生文本生成 endpoint（非 OpenAI 兼容模式）
DASHSCOPE_ENDPOINT = config.aliyun_llm.ENDPOINT

# 模型名称
MODEL_NAME = config.aliyun_llm.MODEL

# 请求超时（秒）
DEFAULT_TIMEOUT = config.aliyun_llm.TIMEOUT


def _get_api_key() -> str:
    """获取 DashScope API Key（来自 .env 的 DASHSCOPE_API_KEY）"""
    return config.alibaba_cloud.DASHSCOPE_API_KEY or ""


# ============================================================
# 阿里云大模型服务类
# ============================================================
class AliyunLLMService:
    """
    阿里云大语言模型服务

    用于文本理解、内容增强和 OCR 识别质量改进。
    """

    # ================================================================
    # OCR 结果增强
    # ================================================================
    @staticmethod
    def enhance_ocr_result(
        original_text: str,
        image_context: Optional[str] = None,
        max_tokens: int = 2000,
    ) -> Dict[str, Any]:
        """
        使用大模型增强 OCR 识别结果（纠错 + 语义补全）

        【策略】
        只做"局部修复"，要求模型不要改变原文意思和结构：
        - 修正明显的形近字/错别字
        - 补全被 OCR 漏掉的标点
        - 不重写、不改写、不扩写

        Args:
            original_text: OCR 原始识别文本
            image_context: 图片上下文（可选，如"八年级数学试卷"）
            max_tokens: 最大输出 token 数

        Returns:
            {
                "success": bool,
                "original_text": str,
                "enhanced_text": str,
                "message": str,
                "processing_time": float,
            }
        """
        start_time = time.time()

        if not original_text or not original_text.strip():
            return AliyunLLMService._error_response(original_text, "原始文本为空")

        api_key = _get_api_key()
        if not api_key:
            return AliyunLLMService._error_response(
                original_text, "未配置 DASHSCOPE_API_KEY"
            )

        # ----------------------------------------------------------
        # 构造 prompt：明确约束，避免模型"过度发挥"
        # ----------------------------------------------------------
        system_prompt = (
            "你是一个严谨的 OCR 文本纠错助手。你的任务是修正 OCR 识别结果中的"
            "错别字、形近字、漏标点等问题。\n"
            "严格要求：\n"
            "1. 不要改变原文的意思和结构\n"
            "2. 不要重写、不要扩写、不要缩写\n"
            "3. 不要添加原文不存在的内容\n"
            "4. 只输出修正后的文本，不要任何解释\n"
        )
        user_content = original_text
        if image_context:
            user_content = (
                f"图片上下文：{image_context}\n\n"
                f"OCR 原始文本：\n{original_text}\n\n"
                "请修正上述 OCR 文本中的明显错误，只输出修正后的文本。"
            )

        try:
            logger.info("🤖 调用通义千问增强 OCR 结果（%d 字符）...", len(original_text))
            enhanced = AliyunLLMService._call_with_messages(
                system_prompt=system_prompt,
                user_content=user_content,
                max_tokens=max_tokens,
            )

            elapsed = time.time() - start_time
            logger.info("✅ LLM 增强完成，耗时 %.2f 秒", elapsed)

            return {
                "success": True,
                "original_text": original_text,
                "enhanced_text": enhanced,
                "message": "文本增强完成",
                "processing_time": round(elapsed, 2),
            }

        except Exception as e:
            elapsed = time.time() - start_time
            logger.error("❌ LLM 增强失败（耗时 %.2f 秒）: %s", elapsed, e)
            return AliyunLLMService._error_response(original_text, str(e))

    # ================================================================
    # 内部：带 messages 的调用封装
    # ================================================================
    @staticmethod
    def _call_with_messages(
        system_prompt: str,
        user_content: str,
        max_tokens: int = 2000,
    ) -> str:
        """
        用 messages 格式调用 DashScope，返回纯文本内容

        Args:
            system_prompt: 系统提示词
            user_content: 用户输入
            max_tokens: 最大输出 token 数

        Returns:
            模型输出的纯文本
        """
        payload = {
            "model": MODEL_NAME,
            "input": {
                "messages": [
                    {"role": "system", "content": system_prompt},
                    {"role": "user", "content": user_content},
                ]
            },
            "parameters": {
                "result_format": "message",   # 要求返回 message 结构
                "max_tokens": max_tokens,
                "temperature": 0.1,           # 纠错场景用低温，输出更稳定
            },
        }

        content = call_aliyun_api(payload)
        if not content:
            raise RuntimeError("LLM 返回内容为空")
        return content.strip()

    # ================================================================
    # 图片理解（保留占位，明确标注）
    # ================================================================
    @staticmethod
    def get_image_understanding(image_description: str) -> Dict[str, Any]:
        """
        使用大模型理解图片内容描述

        ⚠️ 当前为占位实现。如需启用，请用 qwen-vl-max 等视觉模型，
        直接走 vision 接口（参考 aliyun_vision_client.py 的 analyze_paper）。

        Args:
            image_description: 图片的文字描述

        Returns:
            {"success": False, "message": "..."}
        """
        logger.warning("get_image_understanding 尚未实现，如需视觉能力请用 qwen-vl-max")
        return {
            "success": False,
            "message": "该功能未实现，请直接调用阿里云视觉模型（qwen-vl-max）",
        }

    # ================================================================
    # 错误响应
    # ================================================================
    @staticmethod
    def _error_response(original_text: str, message: str) -> Dict[str, Any]:
        return {
            "success": False,
            "original_text": original_text,
            "enhanced_text": "",
            "message": message,
            "processing_time": 0.0,
        }


# ============================================================
# 底层 HTTP 调用
# ============================================================
def call_aliyun_api(
    payload: Dict[str, Any],
    timeout: int = DEFAULT_TIMEOUT,
) -> str:
    """
    调用阿里云 DashScope 文本生成 API（HTTP 原生方式）

    【请求格式】
    POST https://dashscope.aliyuncs.com/api/v1/services/aigc/text-generation/generation
    Header: Authorization: Bearer <DASHSCOPE_API_KEY>
    Body: {
        "model": "qwen-turbo",
        "input": {"messages": [...]},
        "parameters": {"result_format": "message", "max_tokens": 2000}
    }

    【响应格式】
    成功时，内容位于 output.choices[0].message.content

    Args:
        payload: 完整的请求体
        timeout: 请求超时（秒）

    Returns:
        模型输出的纯文本

    Raises:
        RuntimeError: 未配置 key、HTTP 错误、或响应结构异常
    """
    api_key = _get_api_key()
    if not api_key:
        raise RuntimeError("未配置 DASHSCOPE_API_KEY，无法调用 DashScope")

    headers = {
        "Authorization": f"Bearer {api_key}",
        "Content-Type": "application/json",
    }

    try:
        resp = audited_http("dashscope_chat", requests.post,
            DASHSCOPE_ENDPOINT,
            json=payload,
            headers=headers,
            timeout=timeout,
        )
        resp.raise_for_status()
        data = resp.json()

        # DashScope 原生响应：内容在 output.choices[0].message.content
        # 如果 result_format 不是 "message"，内容可能在 output.text
        output = data.get("output") or {}

        # 优先取 message 格式
        choices = output.get("choices") or []
        if choices:
            message = choices[0].get("message") or {}
            content = message.get("content")
            if content:
                return str(content)

        # 回退：text 格式
        text = output.get("text")
        if text:
            return str(text)

        # 都没有：说明请求成功但没有内容，视为异常
        raise RuntimeError(
            "DashScope 响应中未找到内容，原始响应片段: %s"
            % str(data)[:300]
        )

    except requests.Timeout:
        logger.error("❌ DashScope 请求超时（%ss）", timeout)
        raise RuntimeError(f"DashScope 请求超时（{timeout}秒）")
    except requests.HTTPError as e:
        # HTTP 错误时把响应正文带出来，便于排查 key 错误还是参数错误
        body_preview = ""
        if e.response is not None:
            body_preview = (e.response.text or "")[:300]
        logger.error("❌ DashScope HTTP 错误: %s | 响应: %s", e, body_preview)
        raise RuntimeError(f"DashScope HTTP 错误: {e}")
    except RuntimeError:
        raise
    except Exception as e:
        logger.error("❌ DashScope 调用失败: %s", e)
        raise RuntimeError(f"DashScope 调用失败: {e}")