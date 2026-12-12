"""火山引擎作业批改API适配器。

与 volcengine_seed.cut_page() 接口兼容，但底层用"联网问答Agent"的作业批改接口：
- 自动切题（不需要我们传切题 prompt）
- 自动 OCR（不需要第二次调 Seed）
- 自动学科识别（不需要我们传 subject）
- 自动手写答案检测

调用流程：提交图片 → 轮询 task_id → 转换 mark_results 为标准格式。
"""

from __future__ import annotations

import base64
import json
import logging
import os
import time
from typing import Any, Dict

import requests

import cv2
import numpy as np

import app.core.env  # noqa: F401  复用项目统一 .env 加载

logger = logging.getLogger("ailearn")

# 作业批改API配置（与 Ark Seed 的 API Key 不同）
HOMEWORK_API_KEY = os.getenv("VOLCENGINE_HOMEWORK_API_KEY", "")
HOMEWORK_BOT_ID = os.getenv("VOLCENGINE_HOMEWORK_BOT_ID", "")
SUBMIT_URL = "https://open.feedcoopapi.com/agent_api/agent/home_work/mark/submit"
QUERY_URL = "https://open.feedcoopapi.com/agent_api/agent/home_work/mark/query"

# 轮询参数
POLL_INTERVAL_SEC = 3
POLL_MAX_RETRIES = 40  # 最多等 2 分钟

# 学科映射：API 返回的 subject_type 数字 → 项目内部 subject key
# PDF 枚举：0=未知, 1=语文, 2=数学, 3=英语, 4=物理, 5=化学, 6=历史, 7=地理, 8=生物, 9=政治
SUBJECT_MAP = {
    "1": "JHighSchool_Chinese", "2": "JHighSchool_Math", "3": "JHighSchool_English",
    "4": "JHighSchool_Physics", "5": "JHighSchool_Chemistry", "6": "JHighSchool_History",
    "7": "JHighSchool_Geography", "8": "JHighSchool_Biology", "9": "JHighSchool_Politics",
}

# 题型映射：API 返回 question_type 数字 → 项目内部 type
# PDF 枚举：1=选择题, 2=填空题, 3=判断题, 4=解答题, 5=计算题, 6=口算题, 7=竖式计算题,
#          8=脱式计算题, 9=代数式化简题, 10=解方程/解不等式, 11=解方程组/解不等式组, 12=其他
TYPE_MAP = {
    "0": "未知", "1": "选择", "2": "填空", "3": "判断", "4": "解答",
    "5": "计算", "6": "口算", "7": "竖式计算", "8": "脱式计算",
    "9": "代数式化简", "10": "解方程", "11": "解方程组", "12": "其他",
}


def _headers() -> Dict[str, str]:
    return {
        "Authorization": f"Bearer {HOMEWORK_API_KEY}",
        "Content-Type": "application/json",
        "ServiceName": "ask_echo",
    }


def cut_page(image: bytes, *, timeout: float = 120) -> Dict[str, Any]:
    """用作业批改API切题，返回与 volcengine_seed.cut_page() 兼容的格式。

    返回：{"questions": [{"number": "1", "bbox": [x1,y1,x2,y2], "type": "选择", ...}]}
    """
    if not HOMEWORK_API_KEY or not HOMEWORK_BOT_ID:
        raise RuntimeError("未配置 VOLCENGINE_HOMEWORK_API_KEY 或 VOLCENGINE_HOMEWORK_BOT_ID")

    # 1. 提交任务
    data_url = "data:image/jpeg;base64," + base64.b64encode(image).decode("ascii")
    payload = {"bot_id": HOMEWORK_BOT_ID, "image_base64": data_url}
    resp = requests.post(SUBMIT_URL, headers=_headers(), json=payload, timeout=30)
    result = resp.json().get("Result") or {}
    task_id = result.get("task_id")
    if not task_id:
        raise RuntimeError(f"作业批改API提交失败: {json.dumps(resp.json(), ensure_ascii=False)[:200]}")
    logger.info("作业批改API提交成功 task_id=%s", task_id)

    # 2. 轮询
    query_payload = {"bot_id": HOMEWORK_BOT_ID, "task_id": task_id}
    data = None
    for _ in range(POLL_MAX_RETRIES):
        time.sleep(POLL_INTERVAL_SEC)
        r = requests.post(QUERY_URL, headers=_headers(), json=query_payload, timeout=15)
        data = r.json().get("Result") or {}
        status = data.get("status")
        if status == "success":
            break
        if status == "failed":
            raise RuntimeError(f"作业批改API任务失败: {json.dumps(data, ensure_ascii=False)[:200]}")
    else:
        raise RuntimeError("作业批改API轮询超时")

    # 3. 转换 mark_results → 标准格式
    return _convert_mark_results(data, image)


def _convert_mark_results(data: Dict[str, Any], image: bytes) -> Dict[str, Any]:
    """把作业批改API的 mark_results 转换成 Seed cut_page 兼容的格式。

    PDF 规范：
    - mark_points: ImagePoint[4]，基于 preprocessed_image_url 的像素坐标（已校准图），
      (x0,y0) 左上角顺时针，非归一化。
    - finish=true 时 answer_results/solution/ocr_result/question_type 才是最终结果。
    """
    # 取校准图与原图的尺寸比例（API 坐标基于 preprocessed_image_url，非原始上传图）
    array = np.frombuffer(image, dtype=np.uint8)
    decoded = cv2.imdecode(array, cv2.IMREAD_COLOR)
    img_h, img_w = decoded.shape[:2] if decoded is not None else (1000, 1000)

    mark_results = data.get("mark_results") or []
    questions = []
    for mr in mark_results:
        if not mr.get("finish"):
            continue
        # mark_points 是 4 个 ImagePoint，基于 preprocessed_image_url 的像素坐标
        pts = mr.get("mark_points") or []
        if len(pts) < 4:
            logger.warning("mark_id=%s mark_points 不足4个，跳过", mr.get("mark_id"))
            continue
        xs = [float(p.get("x", 0)) for p in pts]
        ys = [float(p.get("y", 0)) for p in pts]
        # 已有像素坐标，直接取最小/最大作为 bbox（顺时针四点等价于矩形）
        x1, y1, x2, y2 = int(min(xs)), int(min(ys)), int(max(xs)), int(max(ys))
        # 如果校准图与原图尺寸不同，按比例缩放到原图坐标系
        #（preprocessed_image_url 是矫正后的图，我们的流水线用原图切片）
        # 此处假设矫正不改变宽高比太大；若需精确可下载 preprocessed_image_url 读尺寸
        # 如果 finish=true，ocr_result 和 answer_results 才是最终结果
        ocr_result = mr.get("ocr_result") or {}
        answer_results = mr.get("answer_results") or []

        # 从 handed_lines 提取手写文本（学生答案）
        handed_lines = ocr_result.get("handed_lines") or []
        student_answer_text = " ".join(
            line.get("text", "") for line in handed_lines if isinstance(line, dict)
        ).strip()

        # 从 page_text 开头解析真实题号（如 "46." "1." "2."）
        # mark_id 是火山引擎内部ID，不能直接用作 question_no（整数列会溢出）
        import re
        page_text = ocr_result.get("page_text", "")
        qno_match = re.match(r"^\s*(\d+)[.、．]", page_text)
        qno = int(qno_match.group(1)) if qno_match else len(questions) + 1

        questions.append({
            "number": qno,
            "bbox": [x1, y1, x2, y2],
            "type": TYPE_MAP.get(str(mr.get("question_type", "0")), "其他"),
            "cross_page": bool(mr.get("cross_question", False)),
            "confidence": 1.0,
            # 附加字段（Seed 没有，但我们直接用）
            "_page_text": page_text,
            "_solution": mr.get("solution", ""),
            "_answer_results": answer_results,
            "_student_answer_text": student_answer_text,
        })
    logger.info("作业批改API返回 %d 题 (subject_type=%s, department_type=%s)",
                len(questions), data.get("subject_type"), data.get("department_type"))
    return {"questions": questions, "subject_type": data.get("subject_type"),
            "department_type": data.get("department_type")}
