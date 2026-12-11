# app/service/ocr/aliyun_vision/paper_cut.py
"""切题路由 + 三策略：结构化 / 普通 / 视觉兜底。"""
import base64
import importlib.metadata
import threading
import json
import re
import time
from io import BytesIO
from typing import Any, Dict, List, Optional, Tuple

from app.core.config import config
from app.core.logger import logger
from .settings import AliyunSettings
from .ocr_sdk import build_ocr_client, measured_ocr
# 引入新增的 parse_structed_subject
from .parser import (
    parse_subject,
    parse_structed_item,
    parse_structed_subject,
    detect_question_type,
    _strip_options_from_stem,
)
from .preprocess import preprocess_for_ocr
from .helpers import recognize_and_analyze, transcribe_formula
from ..task.constants import ALIYUN_SUBJECT_MAP

_RETRYABLE_KEYWORDS = (
    "timed out", "timeout", "connection aborted",
    "connection reset", "connection refused",
    "broken pipe", "unretryableexception", "temporary failure",
)


_FIGURE_CAPTION = re.compile(r"^\s*[（(]?\s*图\s*[（(]\s*([12])\s*[）)]\s*[）)]?\s*$")


def _paired_figure_regions(words, anchors, width, height, box_of):
    """Locate adjacent charts using their standalone numbered captions."""
    result = {}
    if not width or not height:
        return result
    captions = []
    for word in words:
        label = _FIGURE_CAPTION.fullmatch(word.get("word") or "")
        box = box_of(word) if label else None
        if box:
            captions.append((label[1], (box[0] + box[2]) / 2, box[1], box[3]))
    for offset, (number, top) in enumerate(anchors):
        bottom = anchors[offset + 1][1] if offset + 1 < len(anchors) else height
        found = sorted((c for c in captions if top <= c[2] < bottom), key=lambda c: c[0])
        if [c[0] for c in found] != ["1", "2"]:
            continue
        separation = found[1][1] - found[0][1]
        if not width * 0.12 <= separation <= width * 0.5 or abs(found[0][2] - found[1][2]) > width * 0.035:
            continue
        result[str(number)] = [[
            {"x": x - 0.45 * separation, "y": max(top, y1 - 0.69 * separation)},
            {"x": x + 0.45 * separation, "y": min(bottom, y2 + 0.04 * separation)},
        ] for _, x, y1, y2 in found]
    return result


_TASK_LABEL = re.compile(r"^任务([一二三四五六七八九])[：:]")
_TASK_BLANK = re.compile(r"(最大可为|最小可为)[ _＿]*[0-9.．]+[。.]?$")


def _read_table_tasks(words, anchors, page_height, page_width, box_of):
    """Reuse the coordinate OCR to collect numbered prompts in score tables."""
    lines = sorted(
        (box[1], box[0], str(word.get("word") or "").strip())
        for word in words if (box := box_of(word))
    )
    tasks = {}
    for index, (number, top) in enumerate(anchors):
        bottom = anchors[index + 1][1] if index + 1 < len(anchors) else page_height
        question_lines = [line for line in lines if top <= line[0] < bottom]
        starts = [(i, line) for i, line in enumerate(question_lines) if _TASK_LABEL.match(line[2])]
        if len(starts) < 2 or not starts[0][1][2].startswith("任务一"):
            continue
        prompts = []
        for j, (offset, (_, x, label)) in enumerate(starts):
            limit = starts[j + 1][0] if j + 1 < len(starts) else len(question_lines)
            parts = [label]
            for _, left, word in question_lines[offset + 1:limit]:
                if word.startswith(("请帮", "请完成")):
                    break
                if abs(left - x) <= max(12, page_width * 0.018):
                    parts.append(word)
                    if j == len(starts) - 1 and word.startswith(("（结果", "(结果")):
                        break
            prompts.append("".join(_TASK_BLANK.sub(r"\g<1>____", piece) for piece in parts))
        tasks[str(number)] = prompts
    return tasks


class PaperCutRouter:
    """切题路由：管理结构化探测/熔断状态，调度三策略。"""

    def __init__(self, access_key_id: str, access_key_secret: str,
                 api_key: str, ocr_available: bool, vision_available: bool):
        self.access_key_id = access_key_id
        self.access_key_secret = access_key_secret
        self.api_key = api_key
        self.ocr_available = ocr_available
        self.vision_available = vision_available

        self._structed_probe_state: Optional[bool] = None
        self._structed_empty_count: int = 0
        self._structed_req_cls = None
        self._structed_fn = None
        self._probe_lock = threading.Lock()

    def route(self, image_bytes: bytes, subject: str,
              token_collector=None, vision_fallback=None) -> List[Dict[str, Any]]:
        if not self.ocr_available and not self.vision_available:
            raise RuntimeError("阿里云OCR服务与视觉模型均未配置，无法切题")

        # 安全转换学科枚举，防止由于外部漏转导致报错
        safe_subject = ALIYUN_SUBJECT_MAP.get(subject.lower(), "default")

        strategy = AliyunSettings.CUT_STRATEGY
        logger.info("[router] 本次切题策略=%s (原始学科: %s -> 接口学科: %s)",
                    strategy, subject, safe_subject)
        image_bytes = preprocess_for_ocr(image_bytes)

        if strategy == "vision":
            logger.info("[router] 策略=vision，直接走视觉模型端到端切题")
            return self._cut_with_vision(image_bytes, token_collector=token_collector)

        if strategy in ("auto", "structed"):
            with self._probe_lock:
                is_fused = self._structed_probe_state is False

            if is_fused:
                logger.info("[router] 结构化接口已熔断，跳过")
            elif AliyunSettings.USE_STRUCTED:
                structed = self._cut_with_structed(image_bytes, safe_subject, token_collector)
                if structed:
                    return structed
            else:
                logger.info("[router] OCR_USE_STRUCTED=0，跳过结构化层")

        ok, result = self._cut_with_normal(image_bytes, safe_subject, token_collector)
        if ok:
            return result

        if getattr(result, "code", None) == "OcrServiceExpired" or "OcrServiceExpired" in str(result):
            from app.service.ocr.provider_alerts import notify_provider_issue
            notify_provider_issue("aliyun_ocr_expired")
        fallback_enabled = AliyunSettings.ENABLE_VISION_FALLBACK if vision_fallback is None else vision_fallback
        if strategy == "normal" or not fallback_enabled or not self.vision_available:
            raise result
        logger.warning("[router] 普通切题彻底失败，启用视觉模型端到端兜底")
        return self._cut_with_vision(image_bytes, token_collector=token_collector)

    # ---------- 结构化 ----------
    def _probe_structed_api(self) -> Tuple[bool, Any, Any]:
        with self._probe_lock:
            if self._structed_probe_state is not None:
                return (self._structed_probe_state,
                        self._structed_req_cls, self._structed_fn)

        client, _, ocr_models = build_ocr_client(self.access_key_id, self.access_key_secret)

        sdk_versions = []
        for pkg in ("alibabacloud-ocr-api20210707", "alibabacloud-ocr20191203",
                    "alibabacloud_ocr_api20210707"):
            try:
                sdk_versions.append("%s=%s" % (pkg, importlib.metadata.version(pkg)))
            except Exception:
                pass
        logger.info("[structed][probe] SDK 版本=%s", sdk_versions or "未读到")

        try:
            cand_req = [n for n in dir(ocr_models)
                        if n.endswith("Request") and re.search(r"Struct|Paper|Cut", n, re.I)]
        except Exception:
            cand_req = []
        try:
            cand_fn = [n for n in dir(client)
                       if re.search(r"struct|paper|cut|edu", n, re.I)]
        except Exception:
            cand_fn = []
        logger.info("[structed][probe] Request 候选=%s, 方法候选=%s", cand_req, cand_fn)

        req_cls = getattr(ocr_models, "RecognizeEduPaperStructedRequest", None)
        if req_cls is None:
            for n in cand_req:
                if "struct" in n.lower():
                    req_cls = getattr(ocr_models, n, None)
                    if req_cls:
                        logger.info("[structed][probe] 相近命名命中 Request: %s", n)
                        break
        fn = getattr(client, "recognize_edu_paper_structed_with_options", None)
        if fn is None:
            for n in cand_fn:
                if "struct" in n.lower():
                    fn = getattr(client, n, None)
                    if fn:
                        logger.info("[structed][probe] 相近命名命中方法: %s", n)
                        break

        available = bool(req_cls and callable(fn))
        logger.info("[structed][probe] 结论: Request=%s, 方法=%s => 可用=%s",
                    bool(req_cls), bool(fn), available)

        with self._probe_lock:
            if self._structed_probe_state is None:
                self._structed_probe_state = available
                self._structed_req_cls = req_cls
                self._structed_fn = fn
                if not available:
                    logger.warning("[structed][probe] 已熔断，本进程后续页将不再尝试结构化")
            return self._structed_probe_state, self._structed_req_cls, self._structed_fn

    def _cut_with_structed(self, image_bytes: bytes, subject: str, token_collector=None) -> Optional[List[Dict[str, Any]]]:
        if not self.ocr_available:
            return None
        available, req_cls, fn = self._probe_structed_api()
        if not available:
            return None
        try:
            client, runtime, _ = build_ocr_client(self.access_key_id, self.access_key_secret)
            request = req_cls(url="", body=BytesIO(image_bytes),
                              subject=subject, output_oricoord=True)
            logger.info("[structed] 调用精细版结构化切题 (学科: %s)...", subject)
            response = measured_ocr(fn, request, runtime, token_collector, "RecognizeEduPaperStructed")
            data = response.body.to_map()
            raw_json = data.get("Data", "{}")
            raw_data = json.loads(raw_json) if isinstance(raw_json, str) else raw_json

            questions = []

            # 🌟 核心修复：优先解析结构化接口标准的 part_info 字段
            for part in (raw_data.get("part_info") or []):
                for subject_item in (part.get("subject_list") or []):
                    q = parse_structed_subject(subject_item)
                    if q:
                        # 结构化接口会把纯公式当成图片，text 因此被截断，
                        # 用该块的 figure_list 区域做视觉转写补全题干
                        q["figure_boxes"] = subject_item.get("figure_list") or []
                        self._augment_truncated_formula(q, subject_item, image_bytes)
                        questions.append(q)

            # 兼容老版/其它结构兜底
            if not questions and isinstance(raw_data, dict):
                infos = raw_data.get("structuredInfos") or raw_data.get("StructuredInfos") or []
                for item in (infos if isinstance(infos, list) else []):
                    q = parse_structed_item(item)
                    if q:
                        questions.append(q)

            if not questions:
                for page in (raw_data.get("page_list") or []):
                    for subject_item in (page.get("subject_list") or []):
                        q = parse_subject(subject_item)
                        if q:
                            questions.append(q)

            if not questions:
                with self._probe_lock:
                    self._structed_empty_count += 1
                    current_count = self._structed_empty_count
                    fuse_threshold = AliyunSettings.STRUCTED_EMPTY_FUSE
                    if current_count >= fuse_threshold:
                        self._structed_probe_state = False
                        logger.warning("[structed] 连续空响应，已熔断")

                logger.warning("[structed] 返回 0 题（累计 %d/%d）", current_count, fuse_threshold)
                return None

            with self._probe_lock:
                self._structed_empty_count = 0
                self._structed_probe_state = True
            if any(q.get("figure_boxes") for q in questions):
                import cv2
                import numpy as np
                canvas = cv2.imdecode(np.frombuffer(image_bytes, dtype=np.uint8), cv2.IMREAD_COLOR)
                if canvas is not None:
                    for q in questions:
                        q["figure_canvas"] = (canvas.shape[1], canvas.shape[0])
            logger.info("[structed] 精细版结构化切题完成: %d 道题目", len(questions))
            return questions
        except Exception as e:
            logger.warning("[structed] 结构化切题异常，降普通切题: %s", e, exc_info=True)
            return None

    # ---------- 公式区域补全 ----------
    def _augment_truncated_formula(self, q: Dict[str, Any],
                                   item: Dict[str, Any],
                                   image_bytes: bytes) -> None:
        """
        结构化切题把纯公式当成图片返回，导致题干在公式处被截断。

        现象：第 16 题 text 只到 "计算:(3-π)°"，后半段 "-2^{-1}+√(1/4)"
        在 figure_list 里，识别文本为空。题干缺失会让批改模型无法核对。

        做法：仅当题干以运算符/度号/省略号等“明显未结束”的字符结尾，
        且该块有 figure_list 时，裁剪该公式区域交给视觉模型转写，拼回题干。
        不满足条件一律跳过，避免把几何插图误拼进题干。
        """
        if not self.vision_available:
            return
        figures = item.get("figure_list") or []
        text = (q.get("content") or "").strip()
        if not figures or not text:
            return

        # 只在题干疑似被截断时补全：
        # 仅认"数学式明显没结束"的结尾符（运算符/等号/度号/省略号），
        # 不要用逗号、括号（很多正常题干也以它们结尾，会误触发视觉调用）
        tail_tokens = ("+", "-", "×", "÷", "=", "≈", "°", "…", "...")
        if not text.endswith(tail_tokens):
            return

        try:
            import cv2
            import numpy as np

            img = cv2.imdecode(np.frombuffer(image_bytes, dtype=np.uint8),
                               cv2.IMREAD_COLOR)
            if img is None:
                return
            h_img, w_img = img.shape[:2]

            xs, ys = [], []
            for box in figures:
                for p in (box or []):
                    try:
                        xs.append(int(p["x"]))
                        ys.append(int(p["y"]))
                    except (KeyError, ValueError, TypeError):
                        continue
            if not xs or not ys:
                return

            x1 = max(0, min(xs) - 6)
            y1 = max(0, min(ys) - 6)
            x2 = min(w_img, max(xs) + 6)
            y2 = min(h_img, max(ys) + 6)
            if x2 <= x1 or y2 <= y1:
                return

            crop = img[y1:y2, x1:x2]
            ok, buf = cv2.imencode(".png", crop)
            if not ok:
                return
            image_b64 = "data:image/png;base64," + base64.b64encode(buf.tobytes()).decode()

            formula = transcribe_formula(self.api_key, image_b64)
            if formula and formula not in ("无", "没有", "无公式", "无。"):
                q["content"] = text + " " + formula
                q["content_augmented"] = True
                logger.info("[structed] 题干补全: 第%s题 追加公式 %s",
                            q.get("number", "?"), formula[:60])
        except Exception as e:
            logger.warning("[structed] 公式区域补全失败（不影响切题）: %s", e)

    def recognize_page_words(self, image_bytes, token_collector=None):
        if not self.ocr_available:
            return {}

        for attempt in range(2):
            try:
                client, runtime, ocr_models = build_ocr_client(self.access_key_id, self.access_key_secret)
                request = ocr_models.RecognizeAdvancedRequest(url="", body=BytesIO(image_bytes))
                response = measured_ocr(client.recognize_advanced_with_options, request, runtime,
                                        token_collector, "RecognizeAdvanced")
                raw = json.loads(response.body.to_map()["Data"])
                return raw
            except Exception as e:
                logger.warning("[recover] 通用文字识别失败 (%d/2): %s", attempt + 1, e)
        else:
            return {}

    # ---------- 缺号补偿 ----------
    def recover_missing_questions(
        self, image_bytes: bytes, existing_numbers, scoring_rules=None, table_tasks=None, caption_figures=None, question_bounds=None, token_collector=None
    ) -> List[Dict[str, Any]]:
        """
        用"通用文字识别"的题号锚点，补偿切题接口漏掉的题目。

        【为什么需要】
        结构化/普通切题偶发漏题（如整块被并入相邻题、只有图形没文字块），
        漏掉的题号在合并阶段表现为"缺号"。这里用通用文字识别拿到每个词的坐标，
        以"n."作为锚点，按"锚点 → 下一个锚点"的区间裁剪出整题区域，
        并复用该区间内的文字作为题干。

        只补偿 existing_numbers 中不存在的题号，不会覆盖已切出的题。
        """
        raw = self.recognize_page_words(image_bytes, token_collector)

        words = raw.get("prism_wordsInfo") or []
        page_w = int(raw.get("width") or 0)
        page_h = int(raw.get("height") or 0)
        if not words:
            return []

        def _box(word):
            """词的坐标框（左上、右下），坐标与图片像素一致"""
            pos = word.get("pos") or []
            xs = [int(p.get("x", 0)) for p in pos if isinstance(p, dict)]
            ys = [int(p.get("y", 0)) for p in pos if isinstance(p, dict)]
            if not xs or not ys:
                return None
            return min(xs), min(ys), max(xs), max(ys)

        # 1. 收集所有题号锚点："13." / "20、" 这类行首题号
        anchors = []
        for w in words:
            text = (w.get("word") or "").strip()
            m = re.match(r"^(\d{1,3})\s*[.．、](?!\d)", text)
            box = _box(w)
            if not m or not box:
                continue
            num = int(m.group(1))
            if 1 <= num <= 100:
                anchors.append((num, box[1]))
        if not anchors:
            return []
        anchors.sort(key=lambda a: a[1])

        if question_bounds is not None:
            # 只采用页内唯一且顺序明确的题号。重复题号或多栏重叠时保留原切题框。
            from collections import Counter
            by_number = Counter(number for number, _ in anchors)
            if page_w > 0 and page_h > 0 and all(
                first[1] < second[1] for first, second in zip(anchors, anchors[1:])
            ):
                word_boxes = [box for word in words if (box := _box(word))]
                for index, (number, top) in enumerate(anchors):
                    if by_number[number] != 1:
                        continue
                    boundary = anchors[index + 1][1] if index + 1 < len(anchors) else page_h
                    bottom = max((box[3] for box in word_boxes
                                  if top - 3 <= box[1] < boundary), default=top)
                    if top < bottom <= boundary:
                        question_bounds[str(number)] = (page_w, page_h, top, min(boundary, bottom + 8))

        if scoring_rules is not None:
            from app.service.ocr.scoring import section_scores
            lines = [(str(w.get("word") or "").strip(), box[1])
                     for w in words if (box := _box(w))]
            lines.sort(key=lambda item: item[1])
            scoring_rules.extend(section_scores(lines, anchors))

        if table_tasks is not None:
            table_tasks.update(_read_table_tasks(words, anchors, page_h, page_w, _box))

        if caption_figures is not None:
            caption_figures.update(
                (number, (regions, (page_w, page_h))) for number, regions in
                _paired_figure_regions(words, anchors, page_w, page_h, _box).items()
            )

        existing = {str(n).strip() for n in existing_numbers}
        recovered: List[Dict[str, Any]] = []

        # 2. 逐个缺失题号，按"锚点 → 下一锚点"截取内容
        for i, (num, y0) in enumerate(anchors):
            if str(num) in existing:
                continue
            y1 = anchors[i + 1][1] if i + 1 < len(anchors) else (page_h or y0 + 600)
            if y1 <= y0:
                continue

            parts = []
            for w in words:
                box = _box(w)
                if not box:
                    continue
                center_y = (box[1] + box[3]) / 2
                if y0 - 8 <= center_y < y1 - 6:
                    text = (w.get("word") or "").strip()
                    if text:
                        parts.append((box[1], box[0], text))
            parts.sort(key=lambda p: (p[0], p[1]))
            content = " ".join(p[2] for p in parts).strip()
            # 去掉开头的题号本身
            content = re.sub(r"^\d{1,3}\s*[.．、]\s*", "", content)
            if len(content) < 2:
                continue

            stem, options = _strip_options_from_stem(content)
            from .parser import clean_recovered_angle_blank
            stem = clean_recovered_angle_blank(stem)
            qtype = detect_question_type(stem, options, content)
            # 补偿块的文字量大且带小问标记时，基本可判定为大题（解答/证明）
            if qtype in ("未知", "填空题") and len(content) > 150 and re.search(
                r"[（(]1[)）]|求|证明", content
            ):
                qtype = "解答题"
            recovered.append({
                "number": str(num),
                "type": qtype,
                "content": stem,
                "options": options,
                "formulas": [],
                "has_formula": False,
                "has_options": len(options) > 0,
                "student_answer": None,
                "position": {
                    "x": 0,
                    "y": max(0, y0 - 8),
                    "width": page_w or 0,
                    "height": max(60, y1 - y0 + 8),
                },
                "y_min": max(0, y0 - 8),
                "y_max": y1,
                "recovered": True,
            })
            logger.info("[recover] 缺号补偿: 第%s题 (y=%d~%d, %d 字)",
                        num, y0, y1, len(content))

        # 缺失题号已经补过，避免同一题号在同一页被重复添加
        for q in recovered:
            existing.add(str(q["number"]))
        return recovered

    # ---------- 普通切题 ----------
    def _cut_with_normal(self, image_bytes: bytes, subject: str, token_collector=None) -> Tuple[bool, Any]:
        if not self.ocr_available:
            return False, RuntimeError("阿里云OCR服务未配置")

        max_retries = AliyunSettings.CUT_MAX_RETRIES
        client, runtime, ocr_models = build_ocr_client(self.access_key_id, self.access_key_secret)
        last_err = None
        for attempt in range(max_retries + 1):
            body_stream = BytesIO(image_bytes)
            request = ocr_models.RecognizeEduPaperCutRequest(
                image_type="scan", url="", cut_type="question",
                subject=subject, output_oricoord=True, body=body_stream,
            )
            try:
                logger.info("[cut] 调用阿里云普通切题 (学科: %s, 第 %d/%d 次)...",
                            subject, attempt + 1, max_retries + 1)
                response = measured_ocr(client.recognize_edu_paper_cut_with_options, request, runtime,
                                        token_collector, "RecognizeEduPaperCut")
                data = response.body.to_map()
                raw_json = data.get("Data", "{}")
                raw_data = json.loads(raw_json) if isinstance(raw_json, str) else raw_json
                questions = []
                for page in raw_data.get("page_list", []):
                    for subject_item in page.get("subject_list", []):
                        q = parse_subject(subject_item)
                        if q:
                            questions.append(q)
                logger.info("[cut] 普通切题完成: %d 道题目", len(questions))
                return True, questions
            except Exception as e:
                last_err = e
                msg = (str(e) or "").lower()
                if not any(k in msg for k in _RETRYABLE_KEYWORDS):
                    logger.error("[cut] 普通切题失败(不可重试): %s", e, exc_info=True)
                    return False, RuntimeError("阿里云切题识别失败: %s" % e)
                if attempt < max_retries:
                    wait = 2 ** attempt
                    logger.warning("[cut] 网络抖动, %ds 后重试: %s", wait, e)
                    time.sleep(wait)
                else:
                    logger.error("[cut] 普通切题失败(已重试 %d 次): %s", max_retries, e)
        return False, RuntimeError("阿里云切题识别失败(已重试 %d 次): %s" % (max_retries, last_err))

    # ---------- 视觉兜底 ----------
    def _cut_with_vision(self, image_bytes: bytes, token_collector=None) -> List[Dict[str, Any]]:
        if not self.vision_available:
            raise RuntimeError("视觉模型未配置，无法使用视觉兜底切题")
        b64 = base64.b64encode(image_bytes).decode("utf-8")
        data_uri = "data:image/jpeg;base64," + b64
        logger.info("[vision-cut] 视觉模型端到端切题中...")
        parsed = recognize_and_analyze(self.api_key, data_uri, token_collector=token_collector)
        questions = parsed.get("questions", [])
        for q in questions:
            q.setdefault("position", {})
        logger.warning("[vision-cut] 视觉兜底完成: %d 题（无坐标，仅救整题丢失）", len(questions))
        return questions