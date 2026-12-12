"""识别结果直接落库，不做对错判定。

仅写入题目结构和学生作答，所有题目的 grade_status='ungraded' 或 'blank'，is_correct=NULL。
保留复用题库的标准答案（如果命中），但不调用 DeepSeek 判对错/给分/写解析。
"""

import json
from sqlalchemy import text
from app.core.logger import logger
from .constants import map_question_type
from .grading import extract_page_no, stored_solution_steps
from app.service.ocr.text_encoding import repair_mojibake


def save_recognized_questions(db, practice, questions, matches=None, *, prepare_write=None, paper_matches=None):
    """把识别出的题目和学生作答落库，不打分。

    paper_matches: 按试卷名匹配到的题库题目 {question_no: {question_id, content, standard_answer, ...}}
                   命中的题直接复用 question_id，不重复 INSERT。

    返回与 grade_new_questions 兼容的 records 列表：(qid, qno, q, sa, status, None)
    """
    practice_id = practice.id
    matches = matches or {}
    paper_matches = paper_matches or {}
    retained, old_ids = prepare_write() if prepare_write is not None else ({}, set())
    records = []

    for idx, q in enumerate(questions):
        qno = q.get("number", idx + 1)
        gid = q.get("global_id") or f"p0_q{qno}"
        source = matches.get(idx)

        # 拼接 content（题干 + 选项 + 图表说明）
        parts = [str(q["content"])] if q.get("content") else []
        for opt in q.get("options") or []:
            if isinstance(opt, str):
                parts.append(f"【选项】{opt}")
            elif isinstance(opt, dict):
                parts.append(f"【选项】{opt.get('label', '')}. {opt.get('text', '')}")
        if q.get("reference_figure_description"):
            parts.append("【原卷图表说明】" + q["reference_figure_description"])
        content = repair_mojibake("\n".join(p for p in parts if p))[:65535]

        standard_answer = repair_mojibake(q.get("published_answer") or getattr(source, "answer", None) or "")[:500]
        raw_solution = q.get("reference_solution_steps") or stored_solution_steps(getattr(source, "solution_steps", None))
        if isinstance(raw_solution, str) and raw_solution:
            solution_steps = [{"explanation": raw_solution}]
        elif isinstance(raw_solution, list):
            solution_steps = raw_solution
        else:
            solution_steps = None

        # 试卷名匹配到的题：直接复用 question_id，不重复 INSERT
        reused_qid = paper_matches.get(qno, {}).get("question_id") if isinstance(qno, int) else None
        if reused_qid:
            qid = reused_qid
            logger.info("复用试卷名匹配题目 qno=%s qid=%s", qno, qid)
        else:
            qid = retained.pop((str(qno), content), None)
            page = q["page_index"] + 1 if q.get("page_index") is not None else extract_page_no(q.get("crop_path", ""))
            values = {
                "eid": practice_id, "qno": qno, "gid": gid, "page": page,
                "crop": q.get("crop_path"),
                "content": content, "ans": standard_answer,
                "figures": json.dumps(q["figure_paths"], ensure_ascii=False) if q.get("figure_paths") else None,
                "ss": json.dumps(solution_steps, ensure_ascii=False) if solution_steps else None,
                "score": q.get("score"),
                "type": map_question_type(q.get("type", "未知")),
                "kpid": None, "complexity": None,
            }
            if qid is None:
                result = db.execute(text("""
                    INSERT INTO t_question
                    (exam_activity_id, question_no, global_id, page_no, crop_path, figure_paths, content, answer, solution_steps, score, type,
                     knowledge_point_id, cognitive_complexity, deleted, create_time, update_time)
                    VALUES (:eid, :qno, :gid, :page, :crop, :figures, :content, :ans, :ss, :score, :type, :kpid, :complexity, 0, NOW(), NOW())
                """), values)
                qid = result.lastrowid
            else:
                db.execute(text("""
                    UPDATE t_question SET global_id=:gid, page_no=:page, crop_path=:crop, figure_paths=:figures,
                        content=:content, answer=:ans, solution_steps=:ss, score=:score, type=:type,
                        update_time=NOW() WHERE id=:qid AND exam_activity_id=:eid
                """), {**values, "qid": qid})
            db.flush()

        sa = repair_mojibake(q.get("student_answer") or "")
        # 不打分：未作答标 blank，有作答但不可靠标 ungraded
        sa_stripped = sa.strip()

        # 火山引擎API返回的对错结果：_answer_results = [{id, answer_points, correct}]
        api_correct = q.get("_answer_results")
        is_correct = None
        grade_status = "ungraded"
        error_reason = "待人工复核"

        if not sa_stripped:
            grade_status = "blank"
            error_reason = "未作答"
        elif q.get("answer_unconfirmed") or q.get("handwriting_status") == "unreadable":
            error_reason = q.get("ocr_diagnostic") or "作答无法可靠识别"
        elif api_correct and isinstance(api_correct, list) and len(api_correct) > 0:
            # 作业批改API已判定对错：取第一条结果的 correct 字段
            first_result = api_correct[0]
            if isinstance(first_result, dict) and "correct" in first_result:
                is_correct = bool(first_result["correct"])
                grade_status = "graded" if is_correct else "wrong"
                error_reason = "" if is_correct else "批改判定为错误"

        db.execute(text("""
            INSERT INTO t_student_answer
            (exam_activity_id, student_code, question_id, student_answer, is_correct, grade_status,
             obtain_score, error_reason, error_type, knowledge_points, solution_steps,
             create_time, update_time)
            VALUES (:eid, :sc, :qid, :sa, :ic, :gs, NULL, :er, NULL, NULL, :ss, NOW(), NOW())
        """), {
            "eid": practice_id, "sc": practice.student_code, "qid": qid,
            "sa": sa_stripped[:1000], "ic": is_correct, "gs": grade_status, "er": error_reason[:200],
            "ss": json.dumps(solution_steps, ensure_ascii=False) if solution_steps else None,
        })
        records.append((qid, qno, q, sa, grade_status, None))

    # 清理本次未保留的旧题目
    for old_id in old_ids - {record[0] for record in records}:
        db.execute(text("UPDATE t_question SET deleted=1 WHERE id=:id"), {"id": old_id})

    db.execute(text("UPDATE t_practice SET graded_before = 1 WHERE id = :id"), {"id": practice_id})
    logger.info("识别题目已落库（未打分），题数=%d", len(records))
    return records
