"""把批改返回的知识点关联到试题，供错题集和学情统计使用。

只匹配共享目录中的正式名称、确认过的别名或已验证原题的关联。
"""
from typing import List, Optional, Tuple

from sqlalchemy import text


def resolve_answer_knowledge(db, points, subject, status, practice_subject="", reference_points=()):
    """Attach catalogue IDs and retain unresolved names without creating new catalogue entries."""
    evidence = []
    links = {}
    if not points:
        return evidence, []
    stage_prefix = (practice_subject or "").split("_", 1)[0]
    grades = {
        "PrimarySchool": ("一年级", "二年级", "三年级", "四年级", "五年级", "六年级"),
        "JHighSchool": ("七年级", "八年级", "九年级", "初一", "初二", "初三"),
        "SHighSchool": ("高一", "高二", "高三"),
    }.get(stage_prefix)
    trusted = {point["name"]: point["knowledge_id"] for point in reference_points if point.get("knowledge_id")}
    for raw in points:
        point = raw if isinstance(raw, dict) else {"name": str(raw)}
        name = str(point.get("name") or "").strip()[:100]
        if not name:
            continue
        rows = db.execute(text("""
            SELECT DISTINCT k.id, k.name, COALESCE(d.grade, k.grade) AS grade
            FROM t_knowledge_point k
            LEFT JOIN t_knowledge_directory d ON d.knowledge_id = k.id
            WHERE k.subject = :subject AND k.tenant_id IS NULL AND k.deleted = 0 AND k.status = 1
              AND (k.id = :trusted_id OR k.name = :name OR EXISTS (
                SELECT 1 FROM t_knowledge_point_alias a WHERE a.knowledge_id = k.id AND a.alias = :name
              ))
        """), {"subject": subject, "name": name, "trusted_id": trusted.get(name)}).fetchall()
        eligible = [row for row in rows if not grades or not row.grade or row.grade in grades]
        specific = [row for row in eligible if row.grade]
        candidates = specific or eligible
        match = next((row for row in eligible if str(row.id) == str(trusted.get(name))), None)
        if match is None and len(candidates) == 1:
            match = candidates[0]
        basis = str(point.get("evidence") or "").strip()[:300]
        outcome = point.get("outcome")
        if status == "blank":
            outcome = "blank"
        elif status == "ungraded" or not basis or outcome not in ("correct", "wrong"):
            outcome = "uncertain"
        level = point.get("application_complexity")
        item = {
            "name": match.name if match else name,
            "original_name": name,
            "subquestion": str(point.get("subquestion") or "").strip()[:32],
            "outcome": outcome,
            "mastery_level": {"correct": "基本掌握", "wrong": "未掌握"}.get(outcome, ""),
            "evidence": basis if outcome in ("correct", "wrong") else "",
            "application_complexity": level if outcome in ("correct", "wrong") and type(level) is int and 1 <= level <= 3 else None,
        }
        if match:
            item["knowledge_id"] = str(match.id)
            links.setdefault(match.id, None)
        evidence.append(item)
    return evidence, list(links.items())


def link_question_knowledge(
        db,
        question_id: int,
        kp_ids: List[Tuple[int, str]],
        tenant_id: Optional[int] = None,
):
    """把题目和全部知识点写入 t_question_knowledge，第一个标记 primary。"""
    for idx, (kp_id, mastery) in enumerate(kp_ids):
        db.execute(
            text("""
                 INSERT IGNORE INTO t_question_knowledge
                 (question_id, knowledge_id, is_primary, mastery_level,
                  tenant_id, create_time)
                 VALUES (:qid, :kid, :p, :m, :t, NOW())
                 """),
            {"qid": question_id, "kid": kp_id,
             "p": 1 if idx == 0 else 0, "m": mastery, "t": tenant_id},
        )