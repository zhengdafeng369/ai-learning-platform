"""保存整卷批改的逐题结果。

首次批改单独生成并保存标准答案、解析和知识点，复用模式沿用已有题库。
调用者控制事务，题目分数和作答记录随整批结果一起提交或回滚。
"""

import json
import re
from collections import Counter

from sqlalchemy import text

from app.core.logger import logger
from app.service.ocr.question_blocks import choice_handwriting
from app.service.ocr.choice_answers import CHOICE_TYPES, compare_choice, normalize_question_type, printed_text, split_stored_question
from app.service.ocr.question_matching import review_reason_text
from app.service.ocr.scoring import incomplete_subquestions, same_fill_answer
from .assignment_reference import stems_match
from .constants import map_error_type, map_question_type, tag_error_reason
from .knowledge import resolve_answer_knowledge, link_question_knowledge


def clean_student_answer(q_type: str, sa: str) -> str:
    if sa and q_type in CHOICE_TYPES:
        return choice_handwriting(sa) or sa
    return sa


def extract_page_no(crop_path: str) -> int:
    """从切片路径中提取页码（兼容旧的 p{页}_i{序}_第{题}题 与新的 p{页}_第{题}题）"""
    if not crop_path:
        return 0
    m = re.search(r'/p(\d+)_', crop_path)
    return int(m.group(1)) + 1 if m else 0


def local_compare(sa: str, std_ans: str, q_type: str) -> str:
    """
    【本地比对接口】针对客观题极速判分
    """
    if not sa or not sa.strip():
        return "blank"
    if not std_ans or not std_ans.strip():
        return "ungraded"

    if q_type in ("填空", "填空题"):
        return "correct" if same_fill_answer(sa, std_ans) else "wrong"

    # 复用题库时按多选集合判分，标准答案格式不明确则保留待核。
    if q_type == "多选题":
        selected = choice_handwriting(sa)
        expected = choice_handwriting(std_ans)
        if not selected or not expected:
            return "ungraded"
        return "correct" if set(selected) == set(expected) else "wrong"

    if q_type in ("选择题", "单选题", "多选题"):
        s_match = re.search(r'\b([A-H])\b', sa.upper())
        a_match = re.search(r'\b([A-H])\b', std_ans.upper())
        if s_match and a_match:
            return "correct" if s_match.group(1) == a_match.group(1) else "wrong"
        return "ungraded"

    if q_type == "判断题":
        choices = {"正确": True, "对": True, "√": True, "TRUE": True,
                   "错误": False, "错": False, "×": False, "FALSE": False}
        observed = choices.get(sa.strip().upper())
        expected = choices.get(std_ans.strip().upper())
        if observed is None or expected is None:
            return "ungraded"
        return "correct" if observed == expected else "wrong"
    return "ungraded"



def stored_solution_steps(value):
    try:
        steps = json.loads(value) if isinstance(value, str) else value
    except ValueError:
        return []
    return [step for step in steps if isinstance(step, str) and step.strip()] if isinstance(steps, list) else []


def grade_matched_question(service, question, source, subject=None):
    """Compare only the current student's answer against the matched key."""
    answer = source.answer
    student = question["student_answer"]
    result = {"standard_answer": answer}
    result["solution_steps"] = stored_solution_steps(source.solution_steps)

    question["_reused"] = True
    kind = question["type"]
    if response_uncertain(question):
        status, reason = "ungraded", "未能确认学生作答，得分待定"
    elif not student:
        status, reason = "blank", "未作答"
    elif map_question_type(kind) in (1, 2, 3):
        canonical = {1: "选择题", 2: "多选题", 3: "判断题", 4: "填空题"}
        status = (compare_choice(student, answer, question.get("options"), kind == "多选题")
                  if kind in CHOICE_TYPES else local_compare(student, answer, canonical[map_question_type(kind)]))
        question["_local_graded"] = status in ("correct", "wrong")
        reason = {"wrong": "与标准答案不符", "ungraded": "作答格式需复核"}.get(status, "")
    else:
        question["_ai_graded"] = True
        judged = service.compare_written(
            kind, answer, student, question=recognized_question_material(question),
            solution_steps=question.get("scoring_reference") or result.get("solution_steps"),
            maximum=question.get("score"), subject=subject)
        status, reason = judged["status"], judged.get("reason", "")
        result["student_score"] = judged.get("student_score")
    if status == "ungraded":
        question["review_reason"] = reason or "复用批改需复核"
    if question.get("_ai_graded"):
        result["grading_source"] = "deepseek_api"
    result.update(grade_status=status, error_reason=reason)
    return service.explain_wrong_answer(
        dict(question, content=recognized_question_material(question),
             handwriting_text=student if question.get("_original_student_choice") else question.get("handwriting_text")),
        result, subject)


def recognized_question_material(question):
    material = [question.get("content")]
    if question.get("table_expected") or question.get("use_figure_description"):
        material.append(question.get("figure_description"))
    if question.get("use_printed_formulas") and question.get("formulas"):
        material.append("印刷公式 OCR：" + "；".join(question["formulas"]))
    return "\n".join(filter(None, material))


def merge_grading_details(result, details):
    """Only attach a complete solution bundle, without changing the current grade."""
    if not all(details.get(field) for field in ("standard_answer", "solution_steps", "knowledge_points")):
        return result
    return {**result, **{field: details[field] for field in
                         ("standard_answer", "solution_steps", "knowledge_points")}}


def restored_blank_details(result, question, earlier_correct_points):
    """Keep the blank outcome separate from the availability of reference details."""
    points = result.get("knowledge_points") or question.get("reference_knowledge_points") or []
    points = [{**point, "mastery_level": "未掌握"} if isinstance(point, dict)
              else {"name": str(point), "mastery_level": "未掌握"} for point in points]
    steps = question.get("reference_solution_steps") or result.get("solution_steps") or []
    answer = question.get("published_answer") or result.get("standard_answer") or ""
    names = {point.get("name") for point in points}
    feedback = "本题未作答，相关知识点本题未展示掌握。"
    if names & earlier_correct_points:
        feedback = "前面答对了同知识点的题。本题未作答，可核对答题时间安排或是否理解题意。"
    return {**result, "grade_status": "blank", "student_score": 0, "standard_answer": answer,
            "knowledge_points": points, "solution_steps": steps, "error_type": "未作答",
            "error_reason": "未作答", "feedback": feedback,
            "grading_source": "reference_blank"}


def response_uncertain(question):
    return (bool(question.get("choice_mark_conflict"))
            or bool(question.get("answer_unconfirmed"))
            or question.get("handwriting_status") == "unreadable"
            or (question.get("review_reason") or "").startswith(
                ("只识别到第（1）问", "已补全续题题干", "区域内卷面作答", "学生选项无法可靠确认")))


def no_confirmed_response(question):
    return not (question.get("student_answer") or "").strip() or response_uncertain(question)


def paper_recognition_incomplete(questions):
    # A failed cut of most of the paper cannot establish an entirely blank submission.
    return bool(questions
                and all(no_confirmed_response(q) for q in questions)
                and sum(not (q.get("content") or "").strip() for q in questions) * 2 > len(questions))


def grade_new_questions(db, practice, service, questions, subject_code, subject_short, matches=None, *, prepare_write=None, paper_matches=None, rerun_partial=False):
    """按 OCR 全局题号关联模型答复，保证缺失的批改结果不会错配到其他题。"""
    practice_id = practice.id
    question_records = []
    matches = matches or {}
    paper_matches = paper_matches or {}
    recognition_incomplete = paper_recognition_incomplete(questions)
    for q in questions:
        kind_norm = normalize_question_type(q.get("type"))
        if q.get("match_outcome") == "needs_review" and not q.get("review_reason"):
            q["review_reason"] = review_reason_text(q.get("review_reason_code"))
        if not q.get("review_reason") and kind_norm not in CHOICE_TYPES and incomplete_subquestions(q.get("content")):
            q["review_reason"] = "只识别到第（1）问，需核对后续小问再判分"
    matches = {idx: source for idx, source in matches.items()
               if not questions[idx].get("published_answer") or source.answer == questions[idx]["published_answer"]}
    # 仅未命中的题进入完整解题和知识点提取。
    correction_input = []
    for idx, q in enumerate(questions):
        no_response = no_confirmed_response(q)
        answer_unconfirmed = response_uncertain(q)
        sa = "" if no_response else q.get("student_answer") or ""
        source = matches.get(idx)
        if (not q.get("content") or source
                or q.get("review_reason") and not (no_response and q.get("published_answer"))):
            continue
        correction_input.append({
            "global_id": q.get("global_id"),
            "number": q.get("number", idx + 1),
            "type": q.get("type", "未知"),
            "content": recognized_question_material(q),
            "options": q.get("options", []),
            "table_expected": q.get("table_expected", False),
            "published_answer": q.get("published_answer"),
            "scoring_reference": q.get("scoring_reference"),
            "reference_blank": no_response and not answer_unconfirmed,
            "reference_solution_steps": q.get("reference_solution_steps"),
            "reference_knowledge_points": q.get("reference_knowledge_points"),
            "student_answer": sa,
            "answer_unconfirmed": answer_unconfirmed,
            "confirmed_blank": (q.get("handwriting_status") == "blank"
                                and not answer_unconfirmed),
            "handwriting_text": sa if no_response or q.get("_original_student_choice") else q.get("handwriting_text") or sa,
            "score": float(q["score"]) if q.get("score") is not None else None,
        })

    logger.info("本地核对已发布答案及待复核题目，数量: %d", len(correction_input))
    corrected = service.correct_paper(correction_input, subject_code) if correction_input else []
    corrected_by_gid = {c.get("global_id"): c for c in corrected if c.get("global_id")}

    level_inputs = [
        {"id": idx, "content": recognized_question_material(q), "options": q.get("options"),
         "reference_steps": q.get("reference_solution_steps")
         or stored_solution_steps(getattr(matches.get(idx), "solution_steps", None))
         or corrected_by_gid.get(q.get("global_id"), {}).get("solution_steps")}
        for idx, q in enumerate(questions) if (q.get("content") or "").strip()
    ]
    complexity = service.classify_complexity(level_inputs, subject_code)
    difficulty = service.classify_difficulty(level_inputs, subject_code)

    reused = {idx: grade_matched_question(service, questions[idx], source, subject_code)
              for idx, source in matches.items() if not questions[idx].get("review_reason")}
    retained, old_ids = prepare_write() if prepare_write is not None else ({}, set())
    correct_points = {}
    number_counts = Counter(str(q.get("number", idx + 1)) for idx, q in enumerate(questions))
    for idx, q in sorted(enumerate(questions), key=lambda item: int(item[1].get("number") or item[0] + 1)):
        gid = q.get("global_id")
        source = None if q.get("review_reason") else matches.get(idx)
        if q.get("review_reason"):
            c = {**corrected_by_gid.get(gid, {}), "grade_status": "ungraded", "error_reason": q["review_reason"]}
        elif source:
            c = reused[idx]
        else:
            c = corrected_by_gid.get(gid, {})

        # DeepSeek 批改时顺便返回了清洗后的题干（去除图表坐标轴标签等OCR噪声）
        cleaned = (c.get("cleaned_content") or "").strip()
        if cleaned and len(cleaned) >= 10:
            q["content"] = cleaned
            q["content_cleaned_by_llm"] = True

        # DeepSeek 返回的修复后选项列表（只补标签，不改内容；空数组=无法补全）
        repaired_opts = c.get("options_repaired")
        if repaired_opts and isinstance(repaired_opts, list) and len(repaired_opts) >= 2:
            # 防幻想：只在修复后的选项数 >= 原选项数时采用（不删选项）
            original_opts = q.get("options") or []
            if len(repaired_opts) >= len(original_opts):
                q["options"] = [
                    {"label": str(o.get("label", "")).strip(), "text": str(o.get("text", "")).strip()}
                    for o in repaired_opts if isinstance(o, dict)
                ]
                q["options_repaired_by_llm"] = True

        sa = q.get("student_answer") or ""
        qno = q.get("number", idx + 1)

        mark_conflict = bool(q.get("choice_mark_conflict"))
        card_conflict = bool(q.get("answer_sheet_ambiguous"))
        blank_with_stem = not sa.strip() and bool((q.get("content") or "").strip())
        if mark_conflict or card_conflict:
            reason = (q.get("ocr_diagnostic") or "答题卡作答定位冲突，无法确认对应作答") if card_conflict else (
                "选项作答标记冲突，无法确认最终选择")
            c = restored_blank_details(c, q, set())
            c.update(grade_status="ungraded", student_score=None, error_type=None, knowledge_points=[],
                     feedback="", error_reason=reason)
            q["ocr_diagnostic"] = c["error_reason"]
            q["grading_source"] = "no_confirmed_response"
        elif recognition_incomplete and not blank_with_stem:
            q["ocr_diagnostic"] = q.get("ocr_diagnostic") or q.get("review_reason") or c.get("error_reason")
            c.update(grade_status="ungraded", student_score=None, error_type=None, feedback="",
                     error_reason="整卷题干和作答识别不足，无法判断对错")
            q["grading_source"] = "ocr_incomplete"
        elif no_confirmed_response(q) or (c.get("error_reason") or "").startswith("学生选项无法可靠确认"):
            earlier = set().union(*(points for number, points in correct_points.items() if number < int(qno)))
            q["ocr_diagnostic"] = q.get("ocr_diagnostic") or q.get("review_reason") or c.get("error_reason")
            c = restored_blank_details(c, q, earlier)
            if blank_with_stem and not response_uncertain(q):
                q["grading_source"] = "confirmed_blank"
            else:
                c.update(grade_status="ungraded",
                         error_reason=q.get("ocr_diagnostic") or "未识别到完整有效作答",
                         student_score=None, error_type=None, feedback="")
                c["knowledge_points"] = [
                    {key: value for key, value in point.items() if key != "mastery_level"}
                    for point in c.get("knowledge_points", [])
                ]
                q["grading_source"] = "no_confirmed_response"
            q["reference_details_missing"] = [field for field in
                ("standard_answer", "solution_steps", "knowledge_points") if not c.get(field)]

        status = c.get("grade_status", "ungraded")
        if status == "ungraded":
            q.setdefault("review_reason", c.get("error_reason") or "待复核")
        if status not in ("correct", "wrong", "blank", "ungraded"):
            status = "ungraded"

        if not recognition_incomplete and c.get("grading_source") in ("deepseek_api", "exact_math"):
            q["grading_source"] = c["grading_source"]
        if c.get("grading_source") == "deepseek_api":
            q["_ai_graded"] = True
        elif not source and status in ("correct", "wrong"):
            q["_local_graded"] = True
        if status == "blank" and sa.strip():
            status = "ungraded"
            q["review_reason"] = "作答内容与空白标记冲突，待复核"

        # 建知识点
        kp_list = c.get("knowledge_points") or q.get("reference_knowledge_points") or []
        old_knowledge = getattr(source, "previous_knowledge", None)
        copy_knowledge = bool(status != "blank" and source and not source.same_practice and old_knowledge)
        if old_knowledge:
            current_names = {point.get("name") for point in kp_list if isinstance(point, dict)}
            kp_list = [*kp_list, *({"name": name} for point in old_knowledge
                                  if (name := point.get("name") if isinstance(point, dict) else str(point))
                                  and name not in current_names)]
        if status == "correct":
            correct_points[int(qno)] = {point.get("name") if isinstance(point, dict) else str(point)
                                        for point in kp_list}
        kp_list, kp_ids = resolve_answer_knowledge(
            db, kp_list, subject_short, status, subject_code, old_knowledge or ()
        )
        primary_kp_id = source.knowledge_point_id if copy_knowledge and source.knowledge_point_id else (kp_ids[0][0] if kp_ids else None)

        # 拼接 content
        parts = [str(q["content"])] if q.get("content") else []
        for opt in q.get("options") or []:
            parts.append(f"【选项】{opt.get('label', '')}. {opt.get('text', '')}")
        if q.get("reference_figure_description"):
            parts.append("【原卷图表说明】" + q["reference_figure_description"])
        content = "\n".join(p for p in parts if p)[:65535]

        # 入库 t_question
        # answer 存最终答案（客观题本地比对用），solution_steps 单独存解题步骤(JSON)
        standard_answer = (q.get("published_answer") or c.get("standard_answer")
                           or getattr(matches.get(idx), "answer", None) or "")[:500]
        solution_steps = (q.get("reference_solution_steps") or c.get("solution_steps")
                          or stored_solution_steps(getattr(matches.get(idx), "solution_steps", None)))
        q["_reuse_indexable"] = bool(standard_answer.strip()) and status != "ungraded"
        # 难度只接收大模型的 1/2/3，取不到就留空，不写误导性的默认值
        level = difficulty.get(idx)
        level = level if type(level) is int and level in (1, 2, 3) else None
        values = {"eid": practice_id, "qno": qno, "gid": gid or f"p0_q{qno}",
             "page": q["page_index"] + 1 if q.get("page_index") is not None else extract_page_no(q.get("crop_path", "")),
             "qkey": str(q.get("question_key") or q.get("number_key") or qno)[:191],
             "scope": json.dumps(q.get("scope_path") or [], ensure_ascii=False),
             "crop": q.get("crop_path"),
             "content": content, "ans": standard_answer,
             "figures": json.dumps(q["figure_paths"], ensure_ascii=False) if q.get("figure_paths") else None,
             "ss": json.dumps(solution_steps, ensure_ascii=False) if solution_steps else None,
             "score": q.get("score"),
             "type": map_question_type(q.get("type", "未知")), "kpid": primary_kp_id,
             "complexity": complexity.get(idx), "difficulty": level}
        qid = retained.pop((str(qno), content), None)
        if qid is None and q.get("_verified_reference_identity") and number_counts[str(qno)] == 1:
            previous = retained.get((str(qno),))
            if previous:
                old_stem, old_options = split_stored_question(previous[1])
                new_stem, new_options = split_stored_question(content)
                # A verified edition and unique number still require matching visible material.
                old_text, new_text = printed_text(old_stem), printed_text(new_stem)
                new_labels = {option["label"]: printed_text(option["text"]) for option in new_options}
                options_match = all(new_labels.get(option["label"]) == printed_text(option["text"])
                                    for option in old_options)
                verified_first_part = printed_text(q.get("_verified_continuation_stem"))
                exact_continuation = bool(verified_first_part and old_text == verified_first_part
                                          and new_text.startswith(old_text))
                long_match = len(old_text) >= 24 and (new_text.startswith(old_text) or stems_match(new_stem, old_stem))
                if options_match and (exact_continuation or long_match):
                    qid = previous[0]
        # 试卷名匹配到的题：直接复用 question_id，不重复 INSERT
        reused_qid = paper_matches.get(qno, {}).get("question_id") if isinstance(qno, int) else None
        if reused_qid:
            qid = reused_qid
        if qid is None:
            result = db.execute(
                text("""
                 INSERT INTO t_question
                 (exam_activity_id, question_no, global_id, page_no, crop_path, figure_paths, question_key, scope_path, content, answer, solution_steps, score, type,
                  knowledge_point_id, difficulty, cognitive_complexity, deleted, create_time, update_time)
                 VALUES (:eid, :qno, :gid, :page, :crop, :figures, :qkey, :scope, :content, :ans, :ss, :score, :type, :kpid, :difficulty, :complexity, 0, NOW(), NOW())
                 """), values,
            )
            qid = result.lastrowid
        else:
            db.execute(text("""
                UPDATE t_question SET global_id=:gid, page_no=:page, crop_path=:crop, figure_paths=:figures,
                    question_key=:qkey, scope_path=:scope, content=:content, answer=:ans, solution_steps=:ss, score=:score, type=:type,
                    knowledge_point_id=:kpid, difficulty=COALESCE(:difficulty, difficulty),
                    cognitive_complexity=COALESCE(:complexity,cognitive_complexity),
                    update_time=NOW() WHERE id=:qid AND exam_activity_id=:eid
                """), {**values, "qid": qid})
            db.execute(text("DELETE FROM t_question_knowledge WHERE question_id=:qid"), {"qid": qid})
        db.flush()
        if copy_knowledge:
            # 仅复制题目知识点标签，当前作答状态与评语独立保存。
            db.execute(text("""
                INSERT IGNORE INTO t_question_knowledge
                    (question_id,knowledge_id,is_primary,mastery_level,tenant_id,create_time)
                SELECT :qid,knowledge_id,is_primary,NULL,:tenant,NOW()
                FROM t_question_knowledge WHERE question_id=:source
                """), {"qid": qid, "tenant": practice.tenant_id, "source": source.id})
        else:
            link_question_knowledge(db, qid, kp_ids)

        # 入库 t_student_answer
        is_correct = 1 if status == "correct" else (None if status in ("blank", "ungraded") else 0)

        db.execute(
            text("""
                 INSERT INTO t_student_answer
                 (exam_activity_id, student_code, question_id, student_answer, is_correct, grade_status,
                  obtain_score, error_reason, error_type, knowledge_points, solution_steps,
                  alternative_solutions, feedback, create_time, update_time)
                 VALUES (:eid, :sc, :qid, :sa, :ic, :gs, :os, :er, :et, :kp, :ss, :alt, :fb, NOW(), NOW())
                 """),
            {"eid": practice_id, "sc": practice.student_code, "qid": qid,
             "sa": sa[:1000], "ic": is_correct, "gs": status, "os": None,
             "er": tag_error_reason(str(c.get("error_reason") or ""), c.get("error_type", ""), status)[:200] if c else "",
             "et": map_error_type(c.get("error_type", "")) if c else None,
             "kp": json.dumps(kp_list, ensure_ascii=False) if kp_list else None,
             "ss": json.dumps(solution_steps, ensure_ascii=False) if solution_steps else None,
             "alt": json.dumps(c.get("alternative_solutions", []), ensure_ascii=False) if c else None,
             "fb": c.get("feedback") if c else None},
        )
        question_records.append((idx, (qid, qno, q, sa, status, None)))

    # 重跑补页模式：不软删除未出现在本次 questions 里的旧题（那些是其他已成功页的结果）
    if not rerun_partial:
        for old_id in old_ids - {record[0] for _, record in question_records}:
            db.execute(text("UPDATE t_question SET deleted=1 WHERE id=:id"), {"id": old_id})

    # 标记已批改
    db.execute(text("UPDATE t_practice SET graded_before = 1 WHERE id = :id"), {"id": practice_id})
    logger.info("逐题批改结果已写入本次事务")
    return [record for _, record in sorted(question_records)]
