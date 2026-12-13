"""重跑已保存的单题切片，在原题号上更新答案、解析以及整卷分数。

使用练习与题目双键限定查询，并校验切片路径位于 OCR 目录。
"""
import json

from sqlalchemy import text

from app.core.logger import logger
from app.service.ocr.page_question_merge import original_number_for_page
from app.service.ocr.recognition_fallback import read_question_with_fallback
from app.service.ocr.choice_answers import CHOICE_TYPES, option_map, printed_text, relabel_solution_steps, split_stored_question, translate_answer
from app.service.ocr.runtime_settings import RuntimeSettings
from app.service.ocr.ocr_service import OCRService
from app.service.ocr.deepseek_correction_service import DeepSeekCorrectionService

from app.service.ocr.subject_rules import canonical_subject
from .constants import MAP_SUBJECT_SHORT, TaskStatus, map_error_type, map_question_type, tag_error_reason
from .knowledge import resolve_answer_knowledge, link_question_knowledge
from .status import set_completed, lock_active_claim, release_grading_reservation
from .grading_source import record_grading_source
from .grading import response_uncertain, restored_blank_details, stored_solution_steps


def rerun_slice(db, practice, collector):
    logger.info("单题重跑开始，practice_id=%s，question_id=%s", practice.id, practice.rerun_question_id)
    args = {"pid": practice.id, "qid": practice.rerun_question_id, "student": practice.student_code}
    question = db.execute(text("""
        SELECT q.id, q.question_no, q.page_no, q.global_id, q.content, q.score, q.type, q.crop_path, q.figure_paths, q.answer, q.solution_steps,
               a.student_answer,a.grade_status,a.error_reason,
               EXISTS(SELECT 1 FROM t_practice_image i WHERE i.practice_id = :pid AND i.image_type = 2) AS has_card
        FROM t_question q
        LEFT JOIN t_student_answer a ON a.question_id = q.id
             AND a.exam_activity_id = :pid AND a.student_code = :student
        WHERE q.id = :qid AND q.exam_activity_id = :pid AND q.deleted = 0
    """), args).first()
    if not question or not question.page_no:
        raise ValueError("该题未关联到原卷页")
    paths = db.execute(text("""
        SELECT file_path FROM t_practice_image WHERE practice_id=:pid AND image_type=1
        ORDER BY sort_order,id
    """), args).scalars().all()
    page_index = question.page_no - 1
    if not 0 <= page_index < len(paths):
        raise ValueError("该题原卷页不存在")
    image, _ = OCRService._safe_imread(paths[page_index])
    if image is None:
        raise ValueError("该题原卷页无法读取")
    route = "baidu"
    settings = RuntimeSettings()
    subject = canonical_subject(practice.subject)
    printed_number = original_number_for_page(question.question_no, question.page_no, getattr(question, "global_id", None))
    material = read_question_with_fallback(image, printed_number, not question.has_card,
                                           collector, OCRService, page_index, subject)
    question_type = "多选题" if question.type == 2 and material["options"] else material["type"]
    answer = (question.student_answer or "") if question.has_card else material["handwriting_text"]
    answer_source = "retained_answer_sheet" if question.has_card else material.get("handwriting_source") or "baidu:paper_cut_edu"
    figure_paths = question.figure_paths
    options = [f"【选项】{option['label']}. {option['text']}" for option in material["options"]]
    content = "\n".join([material["content"], *options])
    old_stem, old_options = split_stored_question(question.content)
    same_question = bool(printed_text(old_stem)
                         and printed_text(old_stem) == printed_text(material["content"])
                         and question.type == map_question_type(question_type))
    if same_question and question_type in CHOICE_TYPES:
        old_choices = option_map(old_options)
        new_choices = option_map(material["options"])
        same_question = bool(old_choices and set(old_choices.values()) == set(new_choices.values()))
    answer_unconfirmed = (not answer.strip() if question.has_card else response_uncertain(material)
                          or not answer.strip() and material.get("handwriting_status") != "blank")
    preserve_grade = answer_unconfirmed and question.grade_status in ("correct", "wrong", "blank")
    if not same_question or preserve_grade:
        reason = ("单题重跑未能确认与已保存题目一致，已保留原批改结果" if not same_question
                  else "单题重跑未能可靠识别作答，已保留原批改结果")
        lock_active_claim(db, practice)
        record_grading_source(
            db, practice.id, settings, collector, kind="question_rerun", question_id=question.id,
            paper_provider=route, records=[(question.id, question.question_no,
                {"ocr_diagnostic": reason, "provider_outcome":
                 "question_identity_mismatch" if not same_question else "answer_unconfirmed"}, "", "ungraded")],
        )
        db.execute(text("""
            UPDATE t_practice SET status=:status, rerun_question_id=NULL, error_msg=:reason,
                grading_claim=NULL, grading_heartbeat_at=NULL, update_time=NOW() WHERE id=:pid
        """), {**args, "status": TaskStatus.COMPLETED if practice.graded_before else TaskStatus.FAILED,
               "reason": reason})
        release_grading_reservation(db, practice.id)
        db.commit()
        return

    key = question.answer
    if question_type in CHOICE_TYPES:
        if key:
            key = translate_answer(key, old_options, material["options"], question_type == "多选题")
        if question.has_card and answer:
            answer = translate_answer(answer, old_options, material["options"], question_type == "多选题") or ""
    reference_steps = stored_solution_steps(question.solution_steps) if key else []
    if key and question_type in CHOICE_TYPES:
        reference_steps = relabel_solution_steps(reference_steps, old_options, material["options"])
    service = DeepSeekCorrectionService(collector)
    result = service.correct_question({
        "number": question.question_no, "type": question_type, "content": material["content"],
        "options": material["options"], "student_answer": answer, "score": question.score,
        "published_answer": key, "reference_solution_steps": reference_steps or None,
        "review_reason": material.get("review_reason"),
        "answer_unconfirmed": answer_unconfirmed,
    }, subject)
    level_inputs = [{"id": 0, "content": material["content"], "options": material["options"],
                     "figure": material.get("figure_description"),
                     "reference_steps": result.get("solution_steps") or reference_steps}] \
        if material["content"].strip() else []
    complexity = service.classify_complexity(level_inputs, subject).get(0) if level_inputs else None
    difficulty = service.classify_difficulty(level_inputs, subject).get(0) if level_inputs else None
    if key and not result.get("solution_steps"):
        result["solution_steps"] = reference_steps
    if key and not result.get("knowledge_points"):
        result["knowledge_points"] = [{"name": row.name} for row in db.execute(text("""
            SELECT k.name FROM t_question_knowledge qk JOIN t_knowledge_point k ON k.id=qk.knowledge_id
            WHERE qk.question_id=:qid ORDER BY qk.is_primary DESC,qk.knowledge_id
        """), args)]
    result["standard_answer"] = key or result.get("standard_answer") or ""
    if not question.has_card and material.get("choice_mark_conflict"):
        result.update(grade_status="ungraded", student_score=None, error_type=None, feedback="",
                      error_reason="选项作答标记冲突，无法确认最终选择")
    elif not answer.strip() and material["content"].strip():
        result = restored_blank_details(result, {}, set())
        if answer_unconfirmed:
            result.update(grade_status="ungraded", student_score=None, error_type=None, feedback="",
                          knowledge_points=[{key: value for key, value in point.items() if key != "mastery_level"}
                                            for point in result.get("knowledge_points", [])],
                          error_reason="单题重跑未能可靠识别作答，无法确认是否空白", grading_source="no_confirmed_response")
    status = result["grade_status"]

    lock_active_claim(db, practice)
    db.execute(text("DELETE FROM t_practice_reuse_index WHERE practice_id=:pid AND question_id=:qid"), args)
    db.execute(text("DELETE FROM t_practice_paper_ocr_cache WHERE practice_id=:pid"), args)
    points = result.get("knowledge_points") or []
    points, point_ids = resolve_answer_knowledge(
        db, points, MAP_SUBJECT_SHORT.get(subject, "Other"), status, subject
    )
    db.execute(text("DELETE FROM t_question_knowledge WHERE question_id = :qid"), args)
    link_question_knowledge(db, question.id, point_ids)
    steps = json.dumps(result["solution_steps"], ensure_ascii=False) if result.get("solution_steps") else "[]"
    db.execute(text("""
        UPDATE t_question SET crop_path = :crop, answer = :standard, solution_steps = :steps, type = :type, figure_paths = :figures,
          knowledge_point_id = :point,
          difficulty = CASE WHEN BINARY content = BINARY :content THEN COALESCE(:difficulty, difficulty)
                            ELSE :difficulty END,
          cognitive_complexity = CASE WHEN BINARY content = BINARY :content THEN COALESCE(:complexity, cognitive_complexity)
                                      ELSE :complexity END, content = :content, update_time = NOW() WHERE id = :qid
    """), {**args, "standard": result["standard_answer"][:500], "steps": steps,
           "point": point_ids[0][0] if point_ids else None, "content": content, "crop": material["crop_path"],
           "figures": figure_paths if isinstance(figure_paths, (str, type(None))) else json.dumps(figure_paths),
           "type": map_question_type(question_type), "complexity": complexity,
           "difficulty": difficulty if type(difficulty) is int and difficulty in (1, 2, 3) else None})
    db.execute(text("""
        DELETE FROM t_student_answer WHERE exam_activity_id = :pid
          AND question_id = :qid AND student_code = :student
    """), args)
    db.execute(text("""
        INSERT INTO t_student_answer (exam_activity_id, question_id, student_code, student_answer,
          is_correct, grade_status, obtain_score, error_reason, error_type, knowledge_points,
          solution_steps, alternative_solutions, feedback, create_time, update_time)
        VALUES (:pid, :qid, :student, :answer, :correct, :status, :score, :reason,
          :error_type, :points, :steps, :alternatives, :feedback, NOW(), NOW())
    """), {**args, "answer": answer[:1000], "status": status,
           "correct": {"correct": True, "wrong": False}.get(status),
           "score": None,
           "reason": tag_error_reason(result.get("error_reason") or "", result.get("error_type", ""), status)[:200],
           "error_type": map_error_type(result.get("error_type", "")),
           "points": json.dumps(points, ensure_ascii=False), "steps": steps,
           "alternatives": json.dumps(result.get("alternative_solutions") or [], ensure_ascii=False),
           "feedback": result.get("feedback")})
    totals = db.execute(text("""
        SELECT COUNT(CASE WHEN is_correct = 1 THEN 1 END),
               COUNT(CASE WHEN is_correct = 0 THEN 1 END), COUNT(CASE WHEN grade_status = 'blank' THEN 1 END)
        FROM t_student_answer WHERE exam_activity_id = :pid AND student_code = :student
    """), args).one()
    failed_pages = practice.failed_pages.split(",") if practice.failed_pages else None
    record_grading_source(
        db, practice.id, settings, collector, kind="question_rerun", question_id=question.id, paper_provider=route,
        records=[(question.id, question.question_no,
                  {"handwriting_source": answer_source, "grading_source": result.get("grading_source", "unverified"),
                   "provider_outcome": result.get("provider_outcome")}, answer, status)],
        answer_sheet=bool(question.has_card),
    )
    set_completed(db, practice.id, *totals, failed_pages=failed_pages, declared_total=practice.total_score)
    logger.info("单题重跑完成，practice_id=%s，question_id=%s，status=%s", practice.id, question.id, status)
