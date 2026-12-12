from collections import Counter

from sqlalchemy import text
from app.service.ocr.aliyun_vision.vision_api import VisionAccountBlocked
from app.service.ocr.qwen_web import QwenWebUnavailable
from app.core.logger import logger
from app.db.database import SessionLocal
from .constants import (
    FIGURE_SUBJECTS, MAP_SUBJECT_SHORT,
    ALIYUN_SUBJECT_MAP,
)
from app.service.ocr.subject_rules import canonical_subject
from .status import cleanup_existing_questions, set_completed, retry_or_fail, lock_active_claim, StaleGradingClaim
from .normalize import normalize_questions
from .grading_source import record_grading_source
from .reference_completion import complete_references
from .paper_discovery import login_region_hint, read_paper_heading
from .printed_reference_index import record_paper_grading_usage
from .figure_redraw import redraw_missing_figures
from .assignment_reference import apply_assignment_reference
from .answer_recovery import reconcile_partial_card_answers, recover_inline_answers
from app.service.ocr.scoring import assign_printed_scores
from app.service.ocr import question_bank
from .grading import clean_student_answer, grade_new_questions, paper_recognition_incomplete
from .token_usage import TokenUsageCollector, flush_token_usage
from .reuse import (
    find_paper, match_questions, paper_fingerprint, paper_snapshot, read_paper_snapshot,
    remove_duplicate_page_questions, save_index, save_paper_snapshot, save_usage,
)


def prepare_full_grading_write(db, practice):
    lock_active_claim(db, practice)
    old_questions = db.execute(text("""
        SELECT id, question_no, content FROM t_question WHERE exam_activity_id=:id AND deleted=0
        """), {"id": practice.id}).all()
    retained = {}
    number_counts = Counter(str(old.question_no) for old in old_questions)
    for old in old_questions:
        identity = (str(old.question_no), old.content or "")
        retained[identity] = old.id if identity not in retained else None
        if number_counts[identity[0]] == 1:
            retained[(identity[0],)] = (old.id, old.content or "")
    cleanup_existing_questions(db, practice.id, keep_questions=True)
    db.execute(text("DELETE FROM t_practice_reuse_index WHERE practice_id=:id"), {"id": practice.id})
    db.execute(text("DELETE FROM t_question_recognition_feedback WHERE practice_id=:id"), {"id": practice.id})
    return retained, {old.id for old in old_questions}


def process_task_sync(practice_id: int, claim=None):
    """编排试卷识别、批改、提交与失败重试，保持一次整卷处理的事务边界。"""
    db = SessionLocal()
    collector = TokenUsageCollector(practice_id)
    practice = None
    failed_pages = []
    try:
        logger.info("=" * 60)
        logger.info("🔍 开始处理 practice_id=%d", practice_id)

        practice = db.execute(
            text("SELECT * FROM t_practice WHERE id = :id"), {"id": practice_id}
        ).fetchone()
        if not practice or (claim is not None and practice.grading_claim != claim):
            return

        if getattr(practice, "rerun_question_id", None):
            from .rerun import rerun_slice
            from .recognition_feedback import process_feedback
            if not process_feedback(db, practice, collector):
                rerun_slice(db, practice, collector)
            try:
                flush_token_usage(db, collector)
            except Exception as e:
                logger.warning("记录单题重跑 token 失败: %s", e)
            return

        existing_questions = db.execute(
            text("SELECT 1 FROM t_question WHERE exam_activity_id=:eid AND deleted=0 LIMIT 1"),
            {"eid": practice_id},
        ).first()

        subject_alibaba = canonical_subject(practice.subject)
        subject_for_aliyun = ALIYUN_SUBJECT_MAP.get(subject_alibaba, "default")
        subject_short = MAP_SUBJECT_SHORT.get(subject_alibaba, "Other")

        # 2. 获取图片
        images = db.execute(
            text(
                "SELECT image_type, file_path FROM t_practice_image WHERE practice_id = :pid ORDER BY image_type, sort_order"),
            {"pid": practice_id},
        ).fetchall()
        all_paper_paths = [img.file_path for img in images if img.image_type == 1]
        answer_paths = [img.file_path for img in images if img.image_type == 2]
        has_answer_sheet = bool(answer_paths)

        # 重跑时：只读失败页，成功页从数据库复用（不重新调切题API）
        failed_pages_str = getattr(practice, "failed_pages", None) or ""
        failed_page_set = set()
        if failed_pages_str:
            try:
                failed_page_set = {int(p.strip()) for p in failed_pages_str.split(",") if p.strip()}
            except ValueError:
                failed_page_set = set()

        if failed_page_set and existing_questions:
            # 只保留失败页（页码1-based）
            paper_paths = [p for i, p in enumerate(all_paper_paths, 1) if i in failed_page_set]
            logger.info("重跑补跑失败页 practice_id=%d 失败页=%s 跳过成功页=%d/%d",
                        practice_id, sorted(failed_page_set),
                        len(all_paper_paths) - len(paper_paths), len(all_paper_paths))
        else:
            paper_paths = all_paper_paths

        logger.info("批改输入，practice_id=%d，试卷页=%d/%d，答题卡页=%d",
                    practice_id, len(paper_paths), len(all_paper_paths), len(answer_paths))
        if not paper_paths:
            raise ValueError("缺少试卷图片")
        paper_hash = paper_fingerprint(paper_paths)
        same_paper = find_paper(db, practice, paper_hash)

        from app.service.ocr.ocr_service import OCRService
        from app.service.ocr.deepseek_correction_service import DeepSeekCorrectionService

        service = DeepSeekCorrectionService(collector)
        has_figure = subject_alibaba in FIGURE_SUBJECTS

        # 3. OCR 识别，试卷和答题卡共享同一版本的后台配置。
        from app.service.ocr.runtime_settings import load_runtime_settings
        runtime_settings = load_runtime_settings(db)
        native_grading = runtime_settings.ocr_route == "baidu"
        snapshot = None
        paper_reused = False
        if has_answer_sheet:
            paper_result = read_paper_snapshot(db, practice, paper_hash, subject_alibaba,
                                               lambda: OCRService._make_crop_batch_dir(f"{subject_for_aliyun}_{runtime_settings.ocr_route}"),
                                               profile=runtime_settings.paper_cache_profile)
            if paper_result is None:
                paper_result = OCRService.recognize(
                    image_paths=paper_paths, subject=subject_for_aliyun, has_figure=has_figure,
                    engine=runtime_settings.paper_provider, split_questions=True, enable_handwriting=False,
                    token_collector=collector, runtime_settings=runtime_settings,
                )
                snapshot = paper_snapshot(paper_result, runtime_settings.paper_cache_profile)
            else:
                paper_reused = True
                snapshot = paper_snapshot(paper_result, runtime_settings.paper_cache_profile)
                same_paper = True
                logger.info("命中同卷，复用原卷识别结果，仅识别本次答题卡")
            answer_result = OCRService.recognize(
                image_paths=answer_paths, subject=subject_for_aliyun, has_figure=False,
                engine=runtime_settings.handwriting_provider, split_questions=False,
                token_collector=collector, runtime_settings=runtime_settings,
            )
            if not answer_result.get("success"):
                raise ValueError("所选 OCR 链路的答题卡识别失败")
            from app.service.ocr.aliyun_vision.helpers import answer_card_pages, apply_answer_card

            answer_pages = answer_card_pages(answer_result, len(answer_paths))
            answer_provider = answer_result.get("engine") or runtime_settings.handwriting_provider
            answer_page_failures = answer_result.get("answer_page_failures") or []
        else:
            paper_result = OCRService.recognize(
                image_paths=paper_paths, subject=subject_for_aliyun, has_figure=has_figure,
                engine=runtime_settings.paper_provider, split_questions=True, enable_handwriting=True, native_grading=native_grading,
                token_collector=collector, runtime_settings=runtime_settings, defer_crop_recovery=True,
            )
            answer_pages = []
            answer_provider = None
            answer_page_failures = []

        # 重跑场景：不再因仍有失败页而整卷回滚。
        # 新切题成功的页会进 questions 正常入库；仍失败的页记入 failed_pages，下次重跑再补。
        # （之前：existing_questions and failed_pages → raise ValueError，会丢弃本次新切的题）
        if existing_questions and paper_result.get("failed_pages"):
            if collector.qwen_web_error:
                # 千问兜底不可用且还有页失败：仍保留旧结果，但提示需人工复核
                logger.warning("重跑仍有 %d 页失败且千问兜底不可用，保留旧批改结果",
                               len(paper_result.get("failed_pages") or []))
        questions = paper_result.get("questions", [])
        failed_pages = paper_result.get("failed_pages") or []

        # 4.5 试卷名提取与按试卷名批量匹配题库
        # 切题API的 cut_results[*].page_text 是单题文本，不包含页头试卷名。
        # 用 read_paper_heading 单独 OCR 第一页顶部 17% 区域，再交给试卷名匹配。
        from app.service.ocr.paper_name_matcher import extract_paper_name, lookup_by_paper_name, save_detected_paper_name
        paper_matches = {}
        first_page_text = ""
        try:
            first_page_text = read_paper_heading(paper_paths[0], collector) or ""
        except Exception as e:
            logger.warning("读取第一页页头失败，跳过试卷名提取: %s", type(e).__name__)
        detected_name = extract_paper_name(first_page_text)
        if detected_name:
            save_detected_paper_name(db, practice_id, detected_name)
            paper_matches = lookup_by_paper_name(db, detected_name, subject_alibaba)
            if paper_matches:
                logger.info("按试卷名批量匹配题库命中 %d 道题 practice_id=%d", len(paper_matches), practice_id)
                # 把匹配到的标准答案注入题目
                for q in questions:
                    qno = q.get("number")
                    if isinstance(qno, int) and qno in paper_matches:
                        match = paper_matches[qno]
                        if not q.get("published_answer") and match.get("standard_answer"):
                            q["published_answer"] = match["standard_answer"]
                        if not q.get("reference_solution_steps") and match.get("solution_steps"):
                            q["reference_solution_steps"] = match["solution_steps"]
                        if not q.get("knowledge_point_id") and match.get("knowledge_point_id"):
                            q["knowledge_point_id"] = match["knowledge_point_id"]

        # 5. 归一化与提取字段
        questions, duplicate_page_events = remove_duplicate_page_questions(paper_paths, questions, failed_pages)
        for event in duplicate_page_events:
            logger.info("跳过重复页练习题，practice_id=%s，页码=%s，保留页码=%s",
                        practice_id, event["page"], event["retained_page"])
        if not native_grading:
            questions = normalize_questions(questions)
        scoring_rules = paper_result.get("scoring_rules") or []
        assign_printed_scores(questions, scoring_rules)
        declared_totals = {points for start, _, _, points in scoring_rules if start == 0 and points}
        declared_total = next(iter(declared_totals)) if len(declared_totals) == 1 else None
        if has_answer_sheet:
            apply_answer_card(questions, answer_pages, answer_provider)
        apply_assignment_reference(db, practice_id, questions)
        for q in questions:
            raw = q.get("student_answer") or q.get("handwriting_text") or ""
            q["student_answer"] = clean_student_answer(q.get("type", "未知"), raw.strip())
        logger.info("题目归一化完成，题数=%d，有作答=%d，识别失败页=%d",
                    len(questions), sum(bool(q["student_answer"]) for q in questions), len(failed_pages))

        matches, _ = match_questions(db, practice, questions, subject_alibaba, paper_hash, same_paper)
        upload_ip = db.execute(text("SELECT source_ip FROM t_practice_upload_origin WHERE practice_id=:id"),
                               {"id": practice_id}).scalar()
        numbers = [str(q.get("raw_no") or q.get("original_number") or "") for q in questions]
        scores = [q.get("score") for q in questions]
        printed_total_matched = (declared_total is not None and all(number.isdecimal() for number in numbers)
                                 and sorted(map(int, numbers)) == list(range(1, len(questions) + 1))
                                 and not any(q.get("number_adjusted") for q in questions)
                                 and all(score is not None and score > 0 for score in scores)
                                 and sum(scores) == declared_total)
        reference_events = complete_references(
            questions, subject_alibaba, practice.title, matches, practice_id,
            recover_missing=not any(q.get("page_qualified_number") for q in questions), paper_hash=paper_hash,
            printed_total_matched=printed_total_matched and not failed_pages, use_shared_bank=True, declared_total=declared_total,
            read_heading=lambda: read_paper_heading(paper_paths[0], collector), upload_ip=upload_ip,
            read_login_region=lambda: login_region_hint(db, practice.user_id, practice.tenant_id),
        )
        reference_events.extend(duplicate_page_events)
        reference_events.extend(
            {"source": "answer_sheet", "result": "page_failed", **entry}
            for entry in answer_page_failures
        )
        if collector.qwen_web_error:
            reference_events.append({"source": "qwen_web", "result": "unavailable", "reason": collector.qwen_web_error})
        restored = [q for q in questions if q.get("restored_from_reference")]
        if has_answer_sheet and restored:
            unmatched = [q for q in restored if not q.get("student_answer")]
            apply_answer_card(questions, answer_pages, answer_provider, targets=unmatched)
        for q in restored:
            raw = q.get("student_answer") or q.get("handwriting_text") or ""
            q["student_answer"] = clean_student_answer(q.get("type", "未知"), raw.strip())
            # 作用：保留原卷补回题目后已经确认的答题卡空白。
            # 目的：按独立答题卡匹配证据判定，避免统一归一化时将空白改成识别不清。
            confirmed_blank = q.get("answer_sheet_confirmed_blank") or q.get("handwriting_status") == "blank"
            q["answer_unconfirmed"] = bool(q.get("answer_unconfirmed") or
                                           (not q["student_answer"] and not confirmed_blank))
            if q["answer_unconfirmed"]:
                q["handwriting_status"] = "unreadable"
                q.setdefault("ocr_diagnostic", ("原卷已补题，答题卡未匹配到可靠作答" if has_answer_sheet
                                       else "原卷已补题，上传页识别失败，无法确认学生作答"))
            q["reference_blank"] = not q["student_answer"] and not q["answer_unconfirmed"]
        if not questions:
            if collector.qwen_web_error:
                raise QwenWebUnavailable(collector.qwen_web_error)
            raise ValueError(paper_result.get("failure_hint") or "未能定位试题，也未核验到同版原卷")
        if has_answer_sheet:
            reference_events.extend(reconcile_partial_card_answers(
                questions, subject_alibaba, service, OCRService, collector))
        else:
            reference_events.extend(recover_inline_answers(questions, subject_alibaba, service, OCRService, collector))
        if existing_questions and collector.qwen_web_error and paper_recognition_incomplete(questions):
            raise QwenWebUnavailable(collector.qwen_web_error)
        redraw_missing_figures(questions, service, lambda: OCRService._make_crop_batch_dir("figure_redraw"))
        rerun_partial = bool(existing_questions and failed_page_set)
        if rerun_partial:
            # 重跑补页模式：只锁 claim，不清理旧 t_question / t_student_answer
            # 新切题成功的页走 INSERT，旧页的题和作答原样保留
            lock_active_claim(db, practice)
        question_records = grade_new_questions(
            db, practice, service, questions, subject_alibaba, subject_short, matches,
            prepare_write=(None if rerun_partial else (lambda: prepare_full_grading_write(db, practice))),
            paper_matches=paper_matches if detected_name else {},
            rerun_partial=rerun_partial,
        )
        if not failed_pages:
            from .reuse import question_fingerprint
            fingerprints = [question_fingerprint(q, subject_alibaba) for q in questions]
            save_index(db, practice, question_records, fingerprints, paper_hash)

        # 统计与状态更新
        total_correct = sum(1 for r in question_records if r[4] == "correct")
        total_wrong = sum(1 for r in question_records if r[4] == "wrong")
        total_blank = sum(1 for r in question_records if r[4] == "blank")
        if not question_records:
            raise ValueError("没有生成有效批改结果")
        failure_reason = None
        if all(record[4] == "ungraded" for record in question_records):
            failure_reason = "整卷作答无法可靠判定，请检查原图后补传或重新批改"
            if collector.qwen_web_error and any(
                event.get("source") == "deepseek_vision" and event.get("result") == "failed"
                for event in reference_events
            ):
                failure_reason = "DeepSeek 和千问网页版均未能完成作答补读，所有题目待核。请查看详情。"
            logger.warning("整卷仅生成待复核结果，practice_id=%d，题数=%d", practice_id, len(question_records))
        save_paper_snapshot(db, practice, paper_hash, subject_alibaba, snapshot)
        save_usage(db, practice_id, question_records, same_paper)
        record_grading_source(
            db, practice_id, runtime_settings, collector,
            paper_provider=paper_result.get("engine") or runtime_settings.paper_provider,
            paper_reused=paper_reused, records=question_records, answer_sheet=has_answer_sheet,
            reference_events=reference_events,
        )
        if not failure_reason:
            record_paper_grading_usage(db, practice_id, paper_hash, reference_events, len(question_records),
                                       total_correct + total_wrong + total_blank, len(failed_pages))
        set_completed(db, practice_id, total_correct, total_wrong, total_blank, failed_pages, declared_total,
                      failure_reason=failure_reason)
        try:
            question_bank.publish_verified(questions, subject_alibaba)
        except Exception as error:
            logger.warning("发布共享题库失败，不影响已提交的批改：%s", type(error).__name__)
        # token 落库是旁路统计，失败不能影响已完成的批改状态（否则会把成功试卷误判为失败并重试扣费）
        try:
            flush_token_usage(db, collector)
        except Exception as e:
            logger.warning("记录 token 用量失败（不影响批改结果）: %s", e)
        logger.info("整卷批改已提交，practice_id=%d，正确=%d，错误=%d，未作答=%d，待核=%d",
                    practice_id, total_correct, total_wrong, total_blank,
                    len(question_records) - total_correct - total_wrong - total_blank)

    except StaleGradingClaim:
        db.rollback()
        try:
            flush_token_usage(db, collector)
        except Exception as error:
            logger.warning("记录失效批改的用量失败: %s", type(error).__name__)
        logger.info("忽略已失效的批改认领，practice_id=%d", practice_id)
    except Exception as e:
        logger.exception("❌ practice_id=%d 处理失败: %s", practice_id, e)
        # 检查是否已有题目落库——有则保留（不回滚），标记部分完成
        existing = 0
        try:
            existing = db.execute(
                text("SELECT COUNT(*) FROM t_question WHERE exam_activity_id=:eid AND deleted=0"),
                {"eid": practice_id}).scalar() or 0
        except Exception:
            pass
        if existing > 0:
            # 已有部分题目结果：不回滚，直接标记部分完成，下次重跑补跑失败页
            logger.warning("practice_id=%d 失败但已有 %d 道题结果，保留并标记部分完成", practice_id, existing)
            try:
                total_blank = db.execute(
                    text("SELECT COUNT(*) FROM t_student_answer WHERE exam_activity_id=:eid AND (student_answer IS NULL OR student_answer='')"),
                    {"eid": practice_id}).scalar() or 0
                set_completed(db, practice_id, 0, 0, total_blank,
                              failed_pages=failed_pages,
                              failure_reason=f"部分识别完成：{str(e)[:300]}")
                # set_completed 内部已 commit；有题目落库时会标记为 COMPLETED 而非 FAILED（保留部分成功）
            except Exception as e2:
                logger.exception("标记部分完成失败: %s", e2)
                db.rollback()
                retry_or_fail(db, practice_id, str(e), getattr(practice, "update_time", None), claim=claim)
        else:
            # 没有任何题目结果：回滚并重试
            db.rollback()
            try:
                flush_token_usage(db, collector)
            except Exception as e2:
                logger.warning("记录 token 用量失败: %s", e2)
            try:
                if isinstance(e, (VisionAccountBlocked, QwenWebUnavailable)):
                    retry_or_fail(db, practice_id, str(e), getattr(practice, "update_time", None), claim=claim, retryable=False)
                else:
                    retry_or_fail(db, practice_id, str(e), getattr(practice, "update_time", None), claim=claim)
            except Exception as e2:
                logger.exception("标记重试/失败时出错: %s", e2)
    finally:
        db.close()
