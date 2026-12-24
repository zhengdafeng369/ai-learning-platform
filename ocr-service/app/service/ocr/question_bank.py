# pylint: skip-file
# ↑ 项目统一：跳过静态检查

"""共享题库。只复用同学科、同题干和同选项的已核对原卷参考答案。"""

# ============================================================
# 标准库导入
# ============================================================
import hashlib
import json
import unicodedata
import re               # 题干/答案归一化
from typing import Any, Dict, List

# 项目内部
from sqlalchemy import text
from sqlalchemy.sql import bindparam

from app.core.logger import logger


# ============================================================================
# 建表 SQL（幂等）
# ============================================================================
_CREATE_TABLE_SQL = """
CREATE TABLE IF NOT EXISTS t_question_bank (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    content_hash CHAR(40) NOT NULL COMMENT '带版本的题目指纹',
    subject VARCHAR(50) DEFAULT NULL COMMENT '学科编码',
    question_type VARCHAR(20) DEFAULT NULL COMMENT '题型',
    content TEXT COMMENT '题干（便于人工核对）',
    standard_answer TEXT COMMENT '标准答案',
    knowledge_points LONGTEXT COMMENT '知识点 JSON',
    hit_count INT NOT NULL DEFAULT 0 COMMENT '命中次数',
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_qbank_hash (content_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='题目标准答案复用库'
"""

# 建表只需执行一次，进程内缓存标记
_ensured = False


def ensure_table(db) -> None:
    """确保复用表存在（首次调用时建表，之后跳过）"""
    global _ensured
    if _ensured:
        return
    db.execute(text(_CREATE_TABLE_SQL))
    db.commit()
    _ensured = True


# ============================================================================
# 题干归一化与指纹
# ============================================================================
def question_hash(question: Dict[str, Any], subject: str) -> str:
    from app.service.ocr.choice_answers import CHOICE_TYPES, normalize_question_type
    from app.service.ocr.scoring import incomplete_subquestions
    from app.service.ocr.task.reference_completion import printed_material_pending
    from app.service.ocr.subject_rules import canonical_subject
    from app.service.ocr.task.reuse import needs_same_page

    def normalize(value):
        return unicodedata.normalize("NFC", str(value or "").strip().replace("\r\n", "\n"))

    stem = normalize(question.get("content"))
    # 先统一题型词表，避免「选择」与「选择题」算出两个不同指纹
    kind = normalize_question_type(question.get("type"))
    if (len(stem) < 10 or not kind or kind == "未知" or question.get("review_reason")
            or printed_material_pending(question) or incomplete_subquestions(stem)
            or needs_same_page(question) or question.get("figure_description")
            or re.search(r"上题|前题|上述|上文|下文|语篇|选文|听录音|附件|承接|第.{1,8}题的结果", stem)):
        return ""
    options = [(normalize(option.get("label")), normalize(option.get("text")))
               for option in (question.get("options") or [])]
    if kind in CHOICE_TYPES and (len(options) < 2 or any(not all(option) for option in options)):
        return ""
    payload = ["verified-public-paper-v2", canonical_subject(subject), kind, stem, options]
    # 保留现有 CHAR(40) 列；v2 起题型先规范化，旧指纹记录不会命中新键但不报错。
    return hashlib.sha256(json.dumps(payload, ensure_ascii=False).encode("utf-8")).hexdigest()[:40]


# ============================================================================
# 客观题本地比对（与 pipeline.local_compare 规则一致）
# ============================================================================
_OBJECTIVE_TYPES = ("选择题", "单选题", "多选题", "填空题", "判断题")
# 切题API等来源可能返回短形式（选择/多选/判断/填空），本地判分同样按客观题处理
_OBJECTIVE_TYPE_ALIASES = {
    "选择": "选择题", "单选题": "单选题", "单选": "单选题",
    "多选": "多选题", "多选题": "多选题",
    "判断": "判断题", "判断题": "判断题",
    "填空": "填空题", "填空题": "填空题",
}


def is_objective(question_type: str) -> bool:
    """是否客观题（可完全本地判分，不消耗 AI）。兼容短形式与全形式。"""
    t = str(question_type or "").strip()
    return t in _OBJECTIVE_TYPES or t in _OBJECTIVE_TYPE_ALIASES


def local_compare(student_answer: str, standard_answer: str, question_type: str) -> str:
    """
    客观题本地判分

    Returns:
        "correct" / "wrong" / "blank" / "ungraded"
    """
    # None 安全处理
    sa = (student_answer or "").strip()
    std = (standard_answer or "").strip()
    if not sa:
        return "blank"
    if not std:
        return "ungraded"

    if question_type in ("填空", "填空题"):
        from app.service.ocr.scoring import same_fill_answer
        return "correct" if same_fill_answer(sa, std) else "wrong"

    if is_objective(question_type):
        # 提取所有 A-H 字母，排序后比较（支持多选，忽略顺序）
        def _extract_letters(text: str) -> str:
            return "".join(sorted(set(re.findall(r"[A-H]", text.upper()))))
        s_letters = _extract_letters(sa)
        a_letters = _extract_letters(std)
        if s_letters and a_letters:
            return "correct" if s_letters == a_letters else "wrong"

    def norm(value: str) -> str:
        value = value.upper()
        return re.sub(r"[\s\.\,\，\。\（\）\(\)\$\;\；]", "", value)

    s_norm, a_norm = norm(sa), norm(std)
    if s_norm == a_norm or s_norm in a_norm or a_norm in s_norm:
        return "correct"
    return "wrong"


# ============================================================================
# 查询 / 写入
# ============================================================================
def lookup(db, hashes: List[str], subject: str) -> Dict[str, Dict[str, Any]]:
    """
    批量查询题库

    Returns:
        {content_hash: {"question_type":..., "standard_answer":..., "knowledge_points":...}}
    """
    from app.service.ocr.subject_rules import canonical_subject

    hashes = [h for h in hashes if h]
    if not hashes:
        return {}
    stmt = text(
        "SELECT content_hash, question_type, content, standard_answer, knowledge_points, subject "
        "FROM t_question_bank WHERE content_hash IN :hs AND subject = :subject AND standard_answer IS NOT NULL"
    ).bindparams(bindparam("hs", expanding=True))
    rows = db.execute(stmt, {"hs": hashes, "subject": canonical_subject(subject)}).fetchall()
    return {
        row[0]: {
            "question_type": row[1],
            "content": row[2],
            "standard_answer": row[3],
            "knowledge_points": row[4],
            "subject": row[5],
        }
        for row in rows
    }


def increase_hit(db, content_hash: str) -> None:
    """命中计数 +1（用于统计复用收益）"""
    if not content_hash:
        return
    db.execute(
        text("UPDATE t_question_bank SET hit_count = hit_count + 1 WHERE content_hash = :h"),
        {"h": content_hash},
    )


def reference_details(value):
    """Read legacy knowledge lists and the new payload containing reference steps."""
    try:
        data = json.loads(value or "[]")
    except (TypeError, ValueError):
        return {}
    if isinstance(data, list):
        return {"knowledge_points": data}
    return data if isinstance(data, dict) else {}


def answer_identity(answer, kind):
    value = unicodedata.normalize("NFC", str(answer or "")).strip()
    # Collapse layout whitespace but preserve word boundaries, punctuation and math symbols.
    value = " ".join(value.split())
    from app.service.ocr.choice_answers import CHOICE_TYPES
    if kind in CHOICE_TYPES and re.fullmatch(r"[A-Ha-h](?:[\s,，、]*[A-Ha-h])*", value):
        choices = re.findall(r"[A-H]", value.upper())
        if kind == "多选题":
            return "".join(sorted(set(choices)))
        if len(choices) == 1:
            return choices[0]
    if kind in ("填空", "填空题"):
        return re.sub(r"\s*([+×÷=*/<>−])\s*", r"\1", value)
    return value


def save_many(db, records: List[Dict[str, Any]], subject: str) -> int:
    """
    批量写入已核对的原卷答案。若独立来源冲突，停用该指纹。

    Args:
        records: [{"content_hash","question_type","content","standard_answer","knowledge_points"}]
    """
    if not records:
        return 0
    from app.service.ocr.subject_rules import canonical_subject

    stmt = text(
        """
        INSERT INTO t_question_bank
            (content_hash, subject, question_type, content, standard_answer, knowledge_points)
        VALUES (:h, :s, :t, :c, :a, :k)
        ON DUPLICATE KEY UPDATE content_hash = t_question_bank.content_hash
        """
    )
    count = 0
    for rec in sorted(records, key=lambda record: record.get("content_hash") or ""):
        if not rec.get("content_hash") or not str(rec.get("standard_answer") or "").strip():
            continue
        # 注意：content / standard_answer 一律存**原始文本**，供前端展示；
        # 归一化只用于计算 content_hash，绝不会写进展示字段
        db.execute(stmt, {
            "h": rec["content_hash"],
            "s": canonical_subject(subject),
            "t": str(rec.get("question_type") or "")[:20],
            "c": str(rec.get("content") or "")[:60000],
            "a": None if rec.get("conflict") else str(rec["standard_answer"])[:60000],
            "k": rec.get("knowledge_points"),
        })
        # The upsert holds the row lock until commit, including on a duplicate.
        row = db.execute(text("""
            SELECT standard_answer, knowledge_points
            FROM t_question_bank WHERE content_hash=:h FOR UPDATE
        """), {"h": rec["content_hash"]}).one()
        kind = rec.get("question_type")
        if row.standard_answer is not None and (rec.get("conflict") or
                answer_identity(row.standard_answer, kind) != answer_identity(str(rec["standard_answer"])[:60000], kind)):
            db.execute(text("UPDATE t_question_bank SET standard_answer=NULL WHERE content_hash=:h"),
                       {"h": rec["content_hash"]})
        elif row.standard_answer is not None:
            details = reference_details(row.knowledge_points)
            incoming = reference_details(rec.get("knowledge_points"))
            for field in ("solution_steps", "knowledge_points"):
                if not details.get(field) and incoming.get(field):
                    details[field] = incoming[field]
            if details != reference_details(row.knowledge_points):
                db.execute(text("UPDATE t_question_bank SET knowledge_points=:details WHERE content_hash=:h"),
                           {"h": rec["content_hash"], "details": json.dumps(details, ensure_ascii=False)})
        count += 1
    return count


def publish_verified(questions, subject):
    from app.db.database import SessionLocal

    records = []
    for question in questions:
        evidence = next(iter((question.get("_verified_answers") or {}).values()), None)
        if not evidence:
            continue
        fingerprint = question_hash(question, subject)
        answer = str(evidence["answer"]).strip()
        if not fingerprint or not answer:
            continue
        parts = [question["content"]]
        parts.extend(f"【选项】{option['label']}. {option['text']}" for option in question.get("options") or [])
        records.append({
            "content_hash": fingerprint, "question_type": question["type"], "content": "\n".join(parts),
            "standard_answer": answer, "conflict": question.get("_verified_public_conflict", False),
            "knowledge_points": json.dumps({
                "knowledge_points": evidence.get("knowledge_points") or [],
                "solution_steps": evidence.get("solution_steps") or [],
            }, ensure_ascii=False),
        })
    if records:
        with SessionLocal() as db:
            ensure_table(db)
        from app.service.ocr.task.printed_reference_index import add_question_fragments

        with SessionLocal.begin() as db:
            save_many(db, records, subject)
            add_question_fragments(db, subject, [(record["content_hash"], record["content"]) for record in records])


def find_shared_answers(questions, subject):
    from app.db.database import SessionLocal

    hashes = [question_hash(question, subject) for question in questions]
    if not any(hashes):
        return {}
    with SessionLocal() as db:
        ensure_table(db)
        return lookup(db, hashes, subject)


__all__ = [
    "ensure_table",
    "question_hash",
    "is_objective",
    "local_compare",
    "lookup",
    "increase_hit",
    "save_many",
]
