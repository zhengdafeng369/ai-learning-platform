# app/service/ocr/aliyun_vision/client.py
"""门面类 AliyunVisionClient：组合所有子模块，对外接口保持不变。"""
from typing import Any, Dict, List

from app.core.logger import logger
from .settings import AliyunSettings
from .ocr_sdk import recognize_handwriting as _recognize_handwriting
from .paper_cut import PaperCutRouter
from . import helpers


class AliyunVisionClient:
    """阿里云视觉模型客户端（门面）。

    对外方法与拆分前完全一致：
        recognize_paper_cut / extract_handwriting / describe_figure
        recognize_and_analyze / recognize_handwriting / match_answers
    并保留 ocr_available / vision_available 属性。
    """

    def __init__(self, api_key, access_key_id=None, access_key_secret=None):
        self.api_key = api_key
        self.access_key_id = access_key_id
        self.access_key_secret = access_key_secret

        self.vision_available = bool(api_key)
        self.ocr_available = bool(access_key_id and access_key_secret)

        if self.vision_available:
            logger.info("[init] 阿里云视觉模型已配置 (模型: %s)", AliyunSettings.VISION_MODEL)
        if self.ocr_available:
            logger.info("[init] 阿里云OCR服务已配置 (端点: %s)", AliyunSettings.OCR_ENDPOINT)

        self._cut_router = PaperCutRouter(
            access_key_id=access_key_id,
            access_key_secret=access_key_secret,
            api_key=api_key,
            ocr_available=self.ocr_available,
            vision_available=self.vision_available,
        )

    # ---------- 切题 ----------
    def recognize_paper_cut(self, image_bytes, subject="JHighSchool_Math", max_retries=None,
                            token_collector=None, vision_fallback=None):
        """试卷切题识别（三策略路由）。max_retries 参数保留兼容，实际由 .env OCR_CUT_MAX_RETRIES 控制。"""
        return self._cut_router.route(image_bytes, subject, token_collector=token_collector,
                                      vision_fallback=vision_fallback)

    def recognize_page_words(self, image_bytes, token_collector=None):
        return self._cut_router.recognize_page_words(image_bytes, token_collector)

    def recover_missing_questions(self, image_bytes, existing_numbers=None, scoring_rules=None, table_tasks=None, caption_figures=None, question_bounds=None, token_collector=None):
        """用题号锚点补偿切题漏题（返回缺失题目的题目结构）"""
        return self._cut_router.recover_missing_questions(
            image_bytes, existing_numbers or [], scoring_rules, table_tasks, caption_figures, question_bounds, token_collector=token_collector
        )

    # ---------- 视觉分析 ----------
    def describe_figure(self, image_base64, subject_type="通用", token_collector=None):
        return helpers.describe_figure(self.api_key, image_base64, subject_type,
                                       token_collector=token_collector)

    def analyze_paper(self, image_base64, prompt, token_collector=None, stage="vision", max_tokens=None):
        """通用视觉分析（保留对外接口，内部走 helpers 的底层实现）。"""
        return helpers._analyze_paper(self.api_key, image_base64, prompt,
                                      token_collector=token_collector, stage=stage, max_tokens=max_tokens)

    def recognize_and_analyze(self, image_base64, token_collector=None):
        return helpers.recognize_and_analyze(self.api_key, image_base64,
                                             token_collector=token_collector)

    # ---------- 手写 ----------
    def extract_handwriting(self, image_base64, token_collector=None, prompt=None, subject=None):
        """
        提取手写作答

        prompt=None 时用默认提示词（只取最终答案，适合选择/填空）；
        解答题传 AliyunSettings.HANDWRITING_PROMPT_LONG 以保留完整推导过程。
        """
        return helpers.extract_handwriting(self.api_key, image_base64,
                                           token_collector=token_collector,
                                           prompt=prompt, subject=subject)

    def has_handwriting(self, image_base64, token_collector=None):
        """二次确认切片中是否有学生手写笔迹（用于区分假空白）"""
        return helpers.has_handwriting(self.api_key, image_base64,
                                       token_collector=token_collector)

    def recognize_handwriting(self, image_bytes, token_collector=None):
        if not self.ocr_available:
            raise RuntimeError("阿里云OCR服务未配置")
        return _recognize_handwriting(self.access_key_id, self.access_key_secret, image_bytes, token_collector=token_collector)

    # ---------- 答案匹配 ----------
    @staticmethod
    def match_answers(questions, answer_text):
        return helpers.match_answers(questions, answer_text)