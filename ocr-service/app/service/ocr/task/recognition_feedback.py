"""Process one user-reported recognition version without replacing other grades."""

import json

from sqlalchemy import text

from app.core.logger import logger
from app.service.ocr.deepseek_correction_service import DeepSeekCorrectionService
from app.service.ocr.volcano_reading import read_card_volcano, read_question_volcano
from app.service.ocr.ocr_service import OCRService
from app.service.ocr.runtime_settings import RuntimeSettings
from app.service.ocr.subject_rules import canonical_subject
from app.utils.paper_processor import PaperProcessor
from .constants import map_question_type
from .grading_source import record_grading_source
from .reuse import find_paper, match_questions, paper_fingerprint, save_index
from .status import set_completed, lock_active_claim


def photo_outcome(image):
    if image is None or min(image.shape[:2]) < 480:
        return "retake_photo"
    quality = PaperProcessor.assess_quality(image)
    if quality["sharpness"] < .065 or quality["contrast"] < .16:
        return "retake_photo"
    return "undetermined"


def _match_feedback_card(source_numbers, question_id, card_reads):
    from app.service.ocr.answer_matching import match_answers

    paper_questions = [{"number": str(row.question_no),
                        "page_qualified_number": row.question_no is not None and int(row.question_no) >= 1000}
                       for row in source_numbers]
    matched = next((question for row, question in zip(source_numbers, paper_questions)
                    if row.id == question_id), None)
    if matched is None:
        matched = {"student_answer": None}
    else:
        match_answers(paper_questions, card_reads, targets=[matched])
    return matched


def process_feedback(db, practice, collector):
    args = {"pid": practice.id, "qid": practice.rerun_question_id, "student": practice.student_code}
    job = db.execute(text("""
        SELECT f.version,f.attempts,q.question_no,q.page_no,q.score,a.student_answer
        FROM t_question_recognition_feedback f
        JOIN t_question q ON q.id=f.question_id AND q.exam_activity_id=f.practice_id AND q.deleted=0
        JOIN t_student_answer a ON a.question_id=q.id AND a.exam_activity_id=f.practice_id AND a.student_code=:student
        WHERE f.practice_id=:pid AND f.question_id=:qid AND f.pending=TRUE
    """), args).first()
    if not job:
        latest = db.execute(text("""
            SELECT status,rerun_question_id,update_time FROM t_practice WHERE id=:pid FOR UPDATE
        """), args).first()
        if not latest or latest.status != 1 or latest.rerun_question_id != args["qid"] or latest.update_time != practice.update_time:
            db.rollback()
            return True
        db.rollback()  # Release the read lock before a legacy rerun calls OCR.
        return False

    files = db.execute(text("""
        SELECT image_type,file_path FROM t_practice_image WHERE practice_id=:pid
        ORDER BY image_type,sort_order,id
    """), args).all()
    pages = [row.file_path for row in files if row.image_type == 1]
    cards = [row.file_path for row in files if row.image_type == 2]
    has_card = bool(cards)
    image = OCRService._safe_imread(pages[job.page_no - 1])[0] if 0 < job.page_no <= len(pages) else None
    subject = canonical_subject(practice.subject)
    outcome, reason, recognized, crop_path = "undetermined", "系统仍无法可靠确认，得分待定", None, None
    attempt = job.attempts
    route = "volcengine" if attempt < 3 else None

    if attempt >= 3:
        outcome = photo_outcome(image)
        if outcome == "retake_photo":
            reason = f"第 {job.page_no} 页照片清晰度或对比度不足，请重传该页"
    elif image is not None:
        try:
            recognized = read_question_volcano(image, job.question_no, not has_card,
                                               collector, OCRService, job.page_no - 1, subject)
            crop_path = recognized["crop_path"]
            reason = "题目已重识别，缺少可靠的判分依据，得分待定"
            outcome = f"{route}_updated"
        except Exception as error:
            logger.warning("识别反馈未获可用结果，practice=%s question=%s route=%s error=%s",
                           practice.id, job.question_no, route, type(error).__name__)
    else:
        outcome, reason = "retake_photo", f"第 {job.page_no} 页原图无法读取，请重传"

    matches, fingerprints, paper_hash = {}, [], None
    result, answer = {"grade_status": "ungraded", "error_reason": reason}, job.student_answer or ""
    if recognized:
        content, options = recognized["content"], recognized["options"]
        kind = recognized["type"]
        answer = recognized.get("handwriting_text", "")
        if has_card:
            card_reads = []
            answer = ""
            reason = "答题卡作答未能重新确认，得分待定"
            for page, path in enumerate(cards, 1):
                try:
                    pixels, _ = OCRService._safe_imread(path)
                    if pixels is None:
                        raise ValueError("答题卡无法读取")
                    card_text = read_card_volcano(pixels, OCRService, collector)
                except Exception as error:
                    card_text = ""
                    logger.warning("识别反馈的答题卡第%d页失败，practice=%s question=%s error=%s",
                                   page, practice.id, job.question_no, type(error).__name__)
                card_reads.append(card_text)
            # 作用：用整卷有效题号约束单题反馈的答题卡匹配。
            # 目的：避免只传目标题时，把同号的另一题作答误当作唯一匹配。
            source_numbers = db.execute(text("""
                SELECT id, question_no FROM t_question
                WHERE exam_activity_id=:pid AND deleted=0
            """), args).all()
            matched = _match_feedback_card(source_numbers, args["qid"], card_reads)
            answer = matched["student_answer"] or ""
            if matched.get("answer_sheet_ambiguous"):
                reason = matched["ocr_diagnostic"]
        question = {"number": job.question_no, "type": kind, "content": content, "options": options,
                    "student_answer": answer, "score": job.score,
                    "has_figure": bool(recognized.get("figure_description"))}
        paper_hash = paper_fingerprint(pages)
        matches, fingerprints = match_questions(db, practice, [question], subject, paper_hash, find_paper(db, practice, paper_hash))
        if not matches:
            from .assignment_reference import apply_assignment_reference
            apply_assignment_reference(db, practice.id, [question], allow_model_fallback=True, subject=subject)
        from app.service.ocr.question_matching import finalize_question_matching
        finalize_question_matching([question], allow_model_fallback=True, subject=subject)
        grade_question = {**question, "crop_path": crop_path}
        if question.get("review_reason"):
            graded = {
                "standard_answer": question.get("published_answer") or "",
                "grade_status": "ungraded",
                "error_reason": question["review_reason"],
            }
            reason = question["review_reason"]
        else:
            graded = DeepSeekCorrectionService(collector).correct_question(grade_question, subject)
        result = {**result, **graded}
        result.setdefault("grade_status", "ungraded")
        if result["grade_status"] != "ungraded" and not answer.strip():
            result.update(grade_status="ungraded", error_reason=reason)

    # A superseded or already completed worker must not write any grade.
    lock_active_claim(db, practice)
    applied = db.execute(text("""
        UPDATE t_question_recognition_feedback SET version=version+1,pending=FALSE,outcome=:outcome
        WHERE practice_id=:pid AND question_id=:qid AND version=:version AND pending=TRUE
    """), {**args, "outcome": outcome, "version": job.version}).rowcount
    if applied != 1:
        db.rollback()
        return True

    standard = (result.get("standard_answer") or "")[:500]
    steps = json.dumps(result.get("solution_steps") or [], ensure_ascii=False)
    if recognized:
        content = "\n".join([content, *(f"【选项】{item['label']}. {item['text']}" for item in options)])
        figures = json.dumps([crop_path]) if question["has_figure"] else None
        db.execute(text("""
            UPDATE t_question SET crop_path=:crop,content=:content,answer=:standard,solution_steps=:steps,
                type=:type,figure_paths=:figures,knowledge_point_id=NULL,update_time=NOW()
            WHERE exam_activity_id=:pid AND id=:qid AND deleted=0
        """), {**args, "crop": crop_path, "content": content, "standard": standard, "steps": steps,
               "type": map_question_type(kind), "figures": figures})
        db.execute(text("DELETE FROM t_question_knowledge WHERE question_id=:qid"), args)
        previous = matches.get(0)
        if previous:
            db.execute(text("""
                INSERT IGNORE INTO t_question_knowledge(question_id,knowledge_id,is_primary,mastery_level,tenant_id,create_time)
                SELECT :qid,knowledge_id,is_primary,mastery_level,:tenant,NOW()
                FROM t_question_knowledge WHERE question_id=:source
            """), {**args, "tenant": practice.tenant_id, "source": previous.id})
    status = result["grade_status"]
    points = []
    if matches and recognized:
        points = [{"name": row.name} for row in db.execute(text("""
            SELECT k.name FROM t_question_knowledge qk JOIN t_knowledge_point k ON k.id=qk.knowledge_id
            WHERE qk.question_id=:qid
        """), args)]
    db.execute(text("""
        UPDATE t_student_answer SET student_answer=:answer,grade_status=:status,is_correct=:correct,
            obtain_score=:score,error_reason=:reason,error_type=NULL,feedback=:feedback,
            solution_steps=:steps,knowledge_points=:points,alternative_solutions=NULL,update_time=NOW()
        WHERE exam_activity_id=:pid AND question_id=:qid AND student_code=:student
    """), {**args, "answer": answer[:1000], "status": status, "correct": {"correct": 1, "wrong": 0}.get(status),
           "score": None,
           "reason": (result.get("error_reason") or "")[:200], "steps": steps, "feedback": result.get("feedback"),
           "points": json.dumps(points, ensure_ascii=False)})
    if recognized and standard and status != "ungraded":
        save_index(db, practice, [(args["qid"], job.question_no,
                    {**question, "_reuse_indexable": True}, answer, status)], fingerprints, paper_hash)
    totals = db.execute(text("""
        SELECT COUNT(CASE WHEN grade_status='correct' THEN 1 END),
               COUNT(CASE WHEN grade_status='wrong' THEN 1 END),
               COUNT(CASE WHEN grade_status='blank' THEN 1 END)
        FROM t_student_answer WHERE exam_activity_id=:pid AND student_code=:student
    """), args).one()
    record_grading_source(db, practice.id, RuntimeSettings(), collector,
                          kind="recognition_feedback", question_id=args["qid"], paper_provider=route,
                          records=[(args["qid"], job.question_no, {"handwriting_source": route, "recognition_source": route,
                                                           "grading_source": result.get("grading_source")}, answer, status)],
                          answer_sheet=has_card)
    set_completed(db, practice.id, *totals, failed_pages=practice.failed_pages.split(",") if practice.failed_pages else None,
                  declared_total=practice.total_score)
    return True
