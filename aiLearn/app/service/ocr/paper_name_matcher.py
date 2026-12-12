"""试卷名提取与按试卷名批量题库匹配。

从第一页 page_text 提取试卷名称（如"XX中学2024年高三期中考试"），
用于按试卷名批量匹配题库中同一套试卷的所有题目标准答案。
"""

from __future__ import annotations

import logging
import re
from typing import Any, Dict, List, Optional

from sqlalchemy import text

from app.core.logger import logger


# 试卷名常见关键词模式
_PAPER_NAME_PATTERNS = [
    # "XX中学2024年高三上学期期中考试"
    r"([\u4e00-\u9fa5]{2,20}(?:中学|小学|大学|高中|初中|年级|学校).{0,30}(?:期中|期末|月考|模拟|联考|单元|测试|考试))",
    # "2024-2025学年第一学期期中考试"
    r"((?:20\d{2}[-\d]*学年[^，。\n]{0,30}(?:期中|期末|月考|模拟|联考|测试|考试)))",
    # "高二年级化学期中考试"
    r"((?:高一|高二|高三|初一|初二|初三)[^，。\n]{0,20}(?:期中|期末|月考|模拟|联考|测试|考试))",
]


def extract_paper_name(page_text: str) -> Optional[str]:
    """从第一页 OCR 文本中提取试卷名称。

    Returns:
        试卷名称字符串，提取不到返回 None
    """
    if not page_text:
        return None
    # 只取前200字符（试卷名通常在标题位置）
    head = page_text[:200]
    for pattern in _PAPER_NAME_PATTERNS:
        m = re.search(pattern, head)
        if m:
            name = m.group(1).strip()
            # 过滤过短或无意义的
            if len(name) >= 6:
                return name
    return None


def lookup_by_paper_name(db, paper_name: str, subject: str) -> Dict[str, Dict[str, Any]]:
    """按试卷名批量匹配题库。

    如果 t_practice 里有同一试卷名的历史练习，直接取那套题的所有标准答案。

    Returns:
        {question_no: {"content", "standard_answer", "knowledge_points", "solution_steps"}}
    """
    if not paper_name or not paper_name.strip():
        return {}
    paper_name = paper_name.strip()

    # 1. 找同一试卷名的已完成练习
    row = db.execute(
        text("""
            SELECT id FROM t_practice
            WHERE detected_paper_name = :pname AND status = 2 AND deleted = 0
            ORDER BY finish_time DESC LIMIT 1
        """),
        {"pname": paper_name},
    ).fetchone()
    if not row:
        logger.info("按试卷名匹配题库未命中 paper_name=%s", paper_name)
        return {}

    ref_practice_id = row[0]
    logger.info("按试卷名匹配题库命中 paper_name=%s ref_practice_id=%s", paper_name, ref_practice_id)

    # 2. 取那套练习的所有题目+标准答案
    rows = db.execute(
        text("""
            SELECT q.id, q.question_no, q.content, q.answer, q.solution_steps, q.knowledge_point_id
            FROM t_question q
            WHERE q.exam_activity_id = :pid AND q.deleted = 0
            ORDER BY q.question_no
        """),
        {"pid": ref_practice_id},
    ).fetchall()

    result = {}
    for r in rows:
        if r[2]:  # content 非空
            result[r[1]] = {
                "question_id": r[0],
                "content": r[2],
                "standard_answer": r[3],
                "solution_steps": r[4],
                "knowledge_point_id": r[5],
            }
    return result


def save_detected_paper_name(db, practice_id: int, paper_name: str) -> None:
    """保存识别出的试卷名到 t_practice。"""
    if not paper_name or not paper_name.strip():
        return
    paper_name = paper_name.strip()
    db.execute(
        text("UPDATE t_practice SET detected_paper_name = :name WHERE id = :pid AND detected_paper_name IS NULL"),
        {"name": paper_name, "pid": practice_id},
    )
    logger.info("保存试卷名 practice_id=%d paper_name=%s", practice_id, paper_name)
