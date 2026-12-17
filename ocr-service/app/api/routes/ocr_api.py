# pylint: skip-file
# ↑ 项目统一：跳过静态检查

"""
OCR 识别 API 路由模块
=====================
功能：
    - 接收用户上传的试卷图片和答题卡图片
    - 调用 OCR 服务进行文字识别
    - 调用 本地 进行批改分析
    - 返回识别 + 批改结果

【处理流程】
1. 保存试卷图片和答题卡图片（含安全校验 + 失败清理）
2. 试卷：切题识别 → 获取每道题的结构化数据
3. 答题卡：手写体识别 → 获取学生答案文本
4. 答案匹配：将答题卡文本按题号关联到试卷题目
5. 本地 批改：分析对错、错误原因、知识点
6. 返回完整结果

【异步说明】
本文件的 handler 是 async def，但内部 OCR / 本地 / 文件 IO 全是同步阻塞。
为了不阻塞事件循环，所有阻塞操作都通过 `asyncio.to_thread` 放到线程池执行。
"""

# ============================================================
# 标准库导入
# ============================================================
import asyncio
import os
import uuid
from enum import Enum
from pathlib import Path
from typing import List, Literal, Optional

# ============================================================
# 第三方库导入（FastAPI 可选，未安装时降级）
# ============================================================
try:
    from fastapi import APIRouter, File, Form, HTTPException, UploadFile
    HAS_FASTAPI = True
except ImportError:
    APIRouter = None
    UploadFile = None
    File = None
    Form = None
    HTTPException = None
    HAS_FASTAPI = False

# ============================================================
# 项目内部导入
# ============================================================
from app.service.ocr import OCRService
from app.service.ocr.task.constants import FIGURE_SUBJECTS
from app.core.config import config
from app.core.logger import logger


# ============================================================================
# 常量
# ============================================================================
# 从配置读取上传目录（与 file_util.py 保持一致）
UPLOAD_DIR = str(config.upload.UPLOAD_DIR)

# 允许的扩展名（小写，不带点），由 config 统一维护
ALLOWED_EXTENSIONS = {
    ext.lstrip(".") for ext in config.upload.IMAGE_EXTENSIONS
}

# 单次请求最多允许上传的图片数（防止恶意上传）

# 单个文件最大大小（字节），从 config 读取
MAX_FILE_SIZE = config.upload.MAX_FILE_SIZE

# 启动时确保上传目录存在
Path(UPLOAD_DIR).mkdir(parents=True, exist_ok=True)


# ============================================================================
# 学科枚举（对应阿里云 OCR 的 Subject 参数）
# ============================================================================
class PaperSubject(str, Enum):
    """试卷学科枚举，与阿里云 OCR 的 Subject 参数一一对应"""
    # 初中
    PRIMARY_MATH = "PrimarySchool_Math"
    PRIMARY_CHINESE = "PrimarySchool_Chinese"
    PRIMARY_ENGLISH = "PrimarySchool_English"
    JUNIOR_MATH = "JHighSchool_Math"
    JUNIOR_PHYSICS = "JHighSchool_Physics"
    JUNIOR_CHEMISTRY = "JHighSchool_Chemistry"
    JUNIOR_BIOLOGY = "JHighSchool_Biology"
    JUNIOR_CHINESE = "JHighSchool_Chinese"
    JUNIOR_ENGLISH = "JHighSchool_English"
    JUNIOR_HISTORY = "JHighSchool_History"
    JUNIOR_GEOGRAPHY = "JHighSchool_Geography"
    JUNIOR_POLITICS = "JHighSchool_Politics"
    # 高中
    SENIOR_MATH = "SHighSchool_Math"
    SENIOR_PHYSICS = "SHighSchool_Physics"
    SENIOR_CHEMISTRY = "SHighSchool_Chemistry"
    SENIOR_BIOLOGY = "SHighSchool_Biology"
    SENIOR_CHINESE = "SHighSchool_Chinese"
    SENIOR_ENGLISH = "SHighSchool_English"
    SENIOR_HISTORY = "SHighSchool_History"
    SENIOR_GEOGRAPHY = "SHighSchool_Geography"
    SENIOR_POLITICS = "SHighSchool_Politics"


# ============================================================================
# 辅助函数：文件保存（含校验）
# ============================================================================
def _extract_safe_ext(filename: Optional[str]) -> str:
    """
    从原始文件名中提取安全的扩展名

    安全目标：
    - 去掉路径成分：`../a.jpg` → `a.jpg` → 取 `jpg`
    - 只保留字母数字：去掉可能的注入字符
    - 校验白名单：不在白名单内直接拒绝

    Args:
        filename: 用户上传的原始文件名

    Returns:
        小写的安全扩展名（不带点）

    Raises:
        ValueError: 无扩展名或扩展名不在白名单
    """
    if not filename:
        raise ValueError("文件名为空")

    # 只取路径最后一段，防止 `../../evil.jpg` 这种
    base = os.path.basename(filename.replace("\\", "/"))

    # 提取扩展名
    if "." not in base:
        raise ValueError("文件缺少扩展名: %s" % base)
    ext = base.rsplit(".", 1)[-1].lower().strip()

    # 只保留字母数字（防止 `jpg;rm -rf` 这种注入）
    ext = "".join(c for c in ext if c.isalnum())

    # 白名单校验（这是原来缺失的关键检查）
    if ext not in ALLOWED_EXTENSIONS:
        raise ValueError(
            "不支持的文件类型 '%s'，允许: %s"
            % (ext, ", ".join(sorted(ALLOWED_EXTENSIONS)))
        )
    return ext


def _validate_upload_image(file: "UploadFile") -> str:
    """先检查请求临时流，不往业务目录写入未通过校验的图片。"""
    from PIL import Image, UnidentifiedImageError

    ext = _extract_safe_ext(file.filename)
    try:
        file.file.seek(0, os.SEEK_END)
        length = file.file.tell()
        if not 0 < length <= MAX_FILE_SIZE:
            raise ValueError("图片为空或超过 %d MB" % (MAX_FILE_SIZE // (1024 * 1024)))
        file.file.seek(0)
        with Image.open(file.file) as image:
            expected = "jpeg" if ext in {"jpg", "jpeg"} else ext
            if image.format.lower() != expected:
                raise ValueError("图片实际格式与文件名不符")
            if min(image.size) < 160 or image.width * image.height > 32_000_000:
                raise ValueError("图片短边至少 160 像素，总像素不得超过 3200 万")
            image.verify()
        file.file.seek(0)
        with Image.open(file.file) as image:
            image.load()
    except (UnidentifiedImageError, Image.DecompressionBombError, OSError, SyntaxError) as error:
        raise ValueError("图片已损坏或无法解码，请重新选择") from error
    finally:
        file.file.seek(0)
    return ext


def _save_upload_file(file: "UploadFile", upload_dir: str, ext: str) -> str:
    """
    保存单个上传文件（带扩展名校验和大小限制）

    Args:
        file: FastAPI 的 UploadFile 对象
        upload_dir: 保存目录
        ext: 已校验的扩展名

    Returns:
        保存的完整路径

    Raises:
        ValueError: 文件名非法、扩展名不在白名单、文件过大
    """
    # 用 UUID 作为文件名，彻底避免原始文件名带来的任何风险
    unique_name = "%s.%s" % (uuid.uuid4().hex, ext)
    file_path = os.path.join(upload_dir, unique_name)

    # 分块读取，避免一次性把大文件读进内存
    chunk_size = config.upload.READ_CHUNK_SIZE  # 分块读取，避免一次吃满内存
    total_size = 0
    try:
        with open(file_path, "wb") as f:
            while True:
                chunk = file.file.read(chunk_size)
                if not chunk:
                    break
                total_size += len(chunk)
                # 边读边检查大小，超限立即中止并删除半截文件
                if total_size > MAX_FILE_SIZE:
                    raise ValueError(
                        "文件超过大小限制（%d MB）" % (MAX_FILE_SIZE // (1024 * 1024))
                    )
                f.write(chunk)
    except Exception:
        # 任何失败都要清理半截文件，避免留下垃圾
        if os.path.exists(file_path):
            try:
                os.remove(file_path)
            except OSError:
                pass
        raise

    logger.info("💾 文件已保存: %s (%.2f KB)", file_path, total_size / 1024)
    return file_path


def _save_upload_files(
    files: List["UploadFile"], upload_dir: str, file_type: str = "文件", saved_paths=None
) -> List[str]:
    """
    批量保存上传文件

    任意一个失败会抛出异常，调用方负责清理已保存的部分。
    """
    pages = [(file, _validate_upload_image(file)) for file in files]
    paths = []
    try:
        for file, ext in pages:
            paths.append(_save_upload_file(file, upload_dir, ext))
    except Exception:
        # 本批次尚未返回路径，外层只能清理其他已完成的批次。
        _cleanup_files(paths)
        raise

    if saved_paths is not None:
        saved_paths.extend(paths)
    logger.info("📝 %s已保存: %d 张", file_type, len(paths))
    return paths


async def _run_with_upload_files(function, *args, **kwargs):
    """Keep temporary files and upload streams alive until the worker finishes."""
    worker = asyncio.create_task(asyncio.to_thread(function, *args, **kwargs))
    try:
        return await asyncio.shield(worker)
    except asyncio.CancelledError:
        from anyio import CancelScope

        with CancelScope(shield=True):
            while not worker.done():
                try:
                    await asyncio.shield(worker)
                except asyncio.CancelledError:
                    continue
                except Exception:
                    break
        if not worker.cancelled():
            worker.exception()
        raise


def _cleanup_files(paths: List[str]):
    """删除文件列表（异常路径的兜底清理，删除失败也继续删下一个）"""
    for p in paths:
        try:
            if os.path.exists(p):
                os.remove(p)
        except OSError as e:
            logger.warning("清理上传文件失败 %s: %s", p, e)


# ============================================================================
# 辅助函数：本地 批改
# ============================================================================
def _run_local_correction(questions: list, subject: str) -> dict:
    from app.service.ocr.deepseek_correction_service import DeepSeekCorrectionService
    from app.service.ocr.scoring import awarded_score
    from app.service.ocr.task.constants import map_question_type

    corrected = DeepSeekCorrectionService().correct_paper(questions, subject)
    for result in corrected:
        result["student_score"] = awarded_score(result.get("score"), result["grade_status"], result.get("student_score"),
                                               objective=map_question_type(result.get("type", "")) != 5)
    return {"corrected": corrected, "status": "success", "message": "本地批改完成"}

def _apply_question_bank(questions: list, subject: str):
    """Reuse verified answers without drawing new conclusions from uncertain OCR."""
    try:
        from app.db.database import SessionLocal
        from app.service.ocr import question_bank
        from app.service.ocr.deepseek_correction_service import DeepSeekCorrectionService
    except Exception as e:
        logger.warning("题库模块不可用，跳过复用: %s", e)
        return questions, questions, 0

    db = SessionLocal()
    try:
        question_bank.ensure_table(db)
        for q in questions:
            q["content_hash"] = question_bank.question_hash(q, subject)
        bank = question_bank.lookup(
            db, [q["content_hash"] for q in questions if q.get("content_hash")], subject
        )
        if not bank:
            return questions, questions, 0
        missed = [q.get("number") for q in questions
                  if q.get("content_hash") and q["content_hash"] not in bank]
        if missed:
            logger.info("📕 题库未命中 %d 题（本次走完整批改）: %s", len(missed), missed)

        reused_count = 0

        def _apply_result(q, entry, status, reason, proposed=None):
            """把判分结果写回题目结构"""
            nonlocal reused_count
            q["is_correct"] = (
                True if status == "correct"
                else (None if status in ("blank", "ungraded") else False)
            )
            q["error_type"] = (
                "" if status == "correct"
                else {"blank": "未作答", "ungraded": "待复核"}.get(status, "答案错误")
            )
            q["feedback"] = q["error_reason"] = reason
            q["grading_source"] = "local_reuse"
            q["standard_answer"] = entry["standard_answer"]
            q["reused"] = True
            details = question_bank.reference_details(entry["knowledge_points"])
            q["knowledge_points"] = details.get("knowledge_points") or []
            q["solution_steps"] = details.get("solution_steps") or []
            from app.service.ocr.scoring import awarded_score
            q["grade_status"] = status
            q["student_score"] = awarded_score(q.get("score"), status, proposed, objective=question_bank.is_objective(q["type"]))
            question_bank.increase_hit(db, q["content_hash"])
            reused_count += 1

        from app.service.ocr.scoring import incomplete_subquestions

        service = DeepSeekCorrectionService()
        for q in questions:
            if incomplete_subquestions(q.get("content")):
                continue
            entry = bank.get(q.get("content_hash") or "")
            from app.service.ocr.subject_rules import canonical_subject
            if (not entry or not str(entry.get("standard_answer") or "").strip()
                    or not entry.get("subject") or canonical_subject(entry["subject"]) != canonical_subject(subject)):
                continue
            sa = str(q.get("student_answer") or q.get("handwriting_text") or "").strip()
            q_type = q.get("type", "未知")
            from app.service.ocr.choice_answers import (CHOICE_TYPES, compare_choice, printed_text,
                                                        split_stored_question, translate_answer)
            old_stem, stored_options = split_stored_question(entry.get("content"))
            if printed_text(old_stem) != printed_text(q.get("content")) or q_type != entry.get("question_type"):
                continue
            if q_type in CHOICE_TYPES:
                key = translate_answer(entry["standard_answer"], stored_options, q.get("options"), q_type == "多选题")
                if not key:
                    continue
                status = compare_choice(sa, key, q.get("options"), q_type == "多选题")
                _apply_result(q, {**entry, "standard_answer": key}, status, "" if status == "correct" else "选项内容比对")
            elif question_bank.is_objective(q_type) and q_type not in ("填空", "填空题"):
                status = question_bank.local_compare(sa, entry["standard_answer"], q_type)
                reason = "" if status == "correct" else "题库本地比对不符"
                _apply_result(q, entry, status, reason)
            else:
                reviewed = service.compare_written(q_type, entry["standard_answer"], sa,
                                                   question=q.get("content"), maximum=q.get("score"), subject=subject)
                _apply_result(q, entry, reviewed["status"], reviewed["reason"], reviewed.get("student_score"))

        db.commit()
        logger.info("♻️ 题库命中 %d/%d 题",
                    reused_count, len(questions))
        ai_questions = [q for q in questions if not q.get("reused")]
        return questions, ai_questions, reused_count
    except Exception as e:
        db.rollback()
        logger.warning("题库复用失败，本次全部走完整批改: %s", e)
        return questions, questions, 0
    finally:
        db.close()


def _build_question_summary(
    questions: list, corrected: Optional[list]
) -> list:
    """构建题目摘要信息"""
    # 用 is not None 而不是 truthy 判断，空列表也是有效结果
    source = corrected if corrected is not None else questions
    return [
        {
            "number": q.get("number", "?"),
            "original_number": q.get("original_number"),
            "number_adjusted": q.get("number_adjusted", False),
            "type": q.get("type", "未知"),
            "is_correct": q.get("is_correct"),
            "error_type": q.get("error_type", ""),
            "has_handwriting": bool(q.get("handwriting_text", "")),
            "handwriting_status": q.get("handwriting_status"),
            "knowledge_points": [
                kp.get("name", "") for kp in q.get("knowledge_points", [])
            ],
        }
        for q in source
    ]


# ============================================================================
# 路由定义
# ============================================================================
if HAS_FASTAPI and APIRouter is not None:

    router = APIRouter(tags=["OCR识别"])

    @router.post("/parse-paper")
    async def parse_paper_document(file: UploadFile = File(..., description="原生 PDF 或 DOCX 试卷文件")):
        """把试卷切成「大题 → 材料 → 小问」三层结构，供教师校对后布置作业。

        优先使用文档文字层，图片型 PDF 会逐页本地 OCR；不做大模型调用。
        """
        from app.service.ocr.document_paper import parse_document

        body = await file.read()
        if not body:
            raise HTTPException(status_code=400, detail="文件为空")
        try:
            groups = await asyncio.to_thread(parse_document, body)
        except ValueError as error:
            raise HTTPException(status_code=400, detail=f"无法解析该文件：{error}") from error
        questions = [question for group in groups for question in group["questions"]]
        if not questions:
            raise HTTPException(status_code=400, detail=(
                "未识别到题目：可能是扫描件（PDF 无文字层），或题号不是「1.」「1、」这类行首编号。"
                "扫描件请改用拍照上传；Word 自动编号的试卷请先把题号转成普通文字。"))
        return {"success": True, "count": len(questions), "groups": groups, "questions": questions}

    @router.post("/recognize")
    async def ocr_recognize(
        subject: PaperSubject = Form(..., description="试卷学科编码"),
        paper_files: List[UploadFile] = File(..., description="试卷图片列表"),
        answer_files: List[UploadFile] = File(default=[], description="答题卡图片列表（可选）"),
        engine: Literal["baidu", "aliyun", "local"] = Form("baidu", description="OCR引擎"),
    ):
        """试卷 OCR 识别 + 本地 批改主接口"""

        # ----------------------------------------------------------
        # 1. 保存文件（含校验 + 失败清理）
        # ----------------------------------------------------------
        # 用列表记录所有已保存文件，异常时统一清理
        saved_paths: List[str] = []
        try:
            # to_thread：文件 IO 阻塞，放到线程池执行，不卡事件循环
            paper_paths = await _run_with_upload_files(
                _save_upload_files, paper_files, UPLOAD_DIR, "试卷", saved_paths
            )

            if not paper_paths:
                raise HTTPException(status_code=400, detail="至少需要上传一张试卷图片")

            answer_paths = await _run_with_upload_files(
                _save_upload_files, answer_files, UPLOAD_DIR, "答题卡", saved_paths
            )

        except asyncio.CancelledError:
            _cleanup_files(saved_paths)
            raise
        except ValueError as e:
            # 校验失败（扩展名/大小/数量）→ 400，并清理已保存文件
            _cleanup_files(saved_paths)
            raise HTTPException(status_code=400, detail=str(e))
        except HTTPException:
            _cleanup_files(saved_paths)
            raise
        except Exception as e:
            _cleanup_files(saved_paths)
            logger.exception("保存上传文件失败")
            raise HTTPException(status_code=500, detail="保存上传文件失败")

        has_answer_card = len(answer_paths) > 0

        # 之后所有流程无论成功失败，都在 finally 里清理文件
        try:
            # ----------------------------------------------------------
            # 2. 图形检测判断
            # ----------------------------------------------------------
            has_figure = subject in FIGURE_SUBJECTS
            logger.info(
                "📐 图形检测: %s | 答题卡: %s | 引擎: %s",
                "开启" if has_figure else "关闭",
                "有" if has_answer_card else "无",
                engine,
            )

            # ----------------------------------------------------------
            # 3. 试卷识别（阻塞操作，放线程池）
            # ----------------------------------------------------------
            from app.service.ocr.runtime_settings import load_runtime_settings
            runtime_settings = await asyncio.to_thread(load_runtime_settings) if engine in ("baidu", "aliyun") else None
            paper_result = await _run_with_upload_files(
                OCRService.recognize,
                image_paths=paper_paths,
                subject=subject.value,
                has_figure=has_figure,
                engine=engine,
                split_questions=True,
                enable_handwriting=not has_answer_card,
                runtime_settings=runtime_settings,
            )

            if not paper_result.get("success"):
                raise ValueError(paper_result.get("failure_hint") or "原卷识别失败")

            # ----------------------------------------------------------
            # 4. 答题卡识别（可选）
            # ----------------------------------------------------------
            answer_result = {}
            if has_answer_card:
                answer_result = await _run_with_upload_files(
                    OCRService.recognize,
                    image_paths=answer_paths,
                    subject=subject.value,
                    has_figure=False,
                    engine=engine,
                    split_questions=False,
                    runtime_settings=runtime_settings,
                )
            # ----------------------------------------------------------
            # 5. 按页匹配独立答题卡
            # ----------------------------------------------------------
            questions = paper_result.get("questions", [])
            from app.service.ocr.scoring import assign_printed_scores
            assign_printed_scores(questions, paper_result.get("scoring_rules") or [])
            if has_answer_card:
                from app.service.ocr.aliyun_vision.helpers import answer_card_pages, apply_answer_card

                apply_answer_card(questions, answer_card_pages(answer_result, len(answer_paths)),
                                  answer_result.get("engine") or engine)

            # ----------------------------------------------------------
            # 6. 区分"未作答"与"识别失败"（都不送 AI 批改）
            # - 未作答：无答题卡答案 + 确认切片里没有手写笔迹
            # - 识别失败：检测到手写笔迹但模型没提取出来（不能算未作答）
            # 两者都送 AI 批改只会被误判成"错误"，污染统计口径
            # ----------------------------------------------------------
            blank_questions = []
            unreadable_questions = []
            gradable_questions = []
            for q in questions:
                has_answer = bool(str(q.get("student_answer") or "").strip())
                has_handwriting = bool(str(q.get("handwriting_text") or "").strip())
                if q.get("review_reason") or q.get("answer_unconfirmed") or q.get("handwriting_status") == "unreadable":
                    q["is_correct"] = None
                    q["grade_status"] = "ungraded"
                    q["error_type"] = "待复核"
                    q["feedback"] = q.get("ocr_diagnostic") or q.get("review_reason") or "手写识别失败，未能批改"
                    unreadable_questions.append(q)
                elif has_answer or has_handwriting:
                    gradable_questions.append(q)
                else:
                    q["is_correct"] = None          # None = 未作答，不是"错"
                    q["error_type"] = "未作答"
                    q["feedback"] = "未作答"
                    q["grade_status"] = "blank"
                    blank_questions.append(q)

            if blank_questions:
                logger.info(
                    "📭 未作答 %d 题，跳过 AI 批改: %s",
                    len(blank_questions),
                    [q.get("number") for q in blank_questions],
                )
            if unreadable_questions:
                logger.warning(
                    "⚠️ 手写识别失败 %d 题（有笔迹但未提取出内容）: %s",
                    len(unreadable_questions),
                    [q.get("number") for q in unreadable_questions],
                )

            # ----------------------------------------------------------
            # 7. 题目级复用 + 本地 批改
            # 命中题库的题不整题调用 AI；只有未命中的题才走完整批改
            # ----------------------------------------------------------
            reused_count = 0
            ai_questions = gradable_questions
            if gradable_questions:
                _, ai_questions, reused_count = await asyncio.to_thread(
                    _apply_question_bank, gradable_questions, subject.value
                )

            correction_info = {"corrected": None, "status": "skipped",
                               "message": "无需 AI 批改（全部题目未作答或识别失败）"}
            if ai_questions:
                correction_info = await asyncio.to_thread(
                    _run_local_correction, ai_questions, subject.value
                )
            elif gradable_questions and reused_count:
                # 所有可进入本地比对的题均已命中。
                correction_info["message"] = "全部题目命中题库，未调用完整 AI 批改"

            corrected_questions = correction_info["corrected"]

            # ----------------------------------------------------------
            # 8. 按原始顺序合并批改结果（未作答的题保留在响应里）
            # ----------------------------------------------------------
            final_questions = questions
            if corrected_questions is not None:
                ai_ids = {id(q) for q in ai_questions}
                corrected_iter = iter(corrected_questions)
                merged = []
                for q in questions:
                    if id(q) in ai_ids:
                        merged.append(next(corrected_iter))
                    else:
                        merged.append(q)
                final_questions = merged

            from app.service.ocr.local_grading import uniform_question
            final_questions = [uniform_question(q) for q in final_questions]
            return {
                "success": paper_result.get("success", False),
                "engine": paper_result.get("engine", "unknown"),
                "subject": subject.value,
                "has_figure": has_figure,
                "has_answer_card": has_answer_card,
                "processing_time": paper_result.get("processing_time", 0),
                "total_questions": len(questions),
                "blank_count": len(blank_questions),
                "unreadable_count": len(unreadable_questions),
                "reused_count": reused_count,
                "ai_graded_count": 0,
                "questions": final_questions,
                "question_summary": _build_question_summary(final_questions, None),
                "answer_text": "\n".join(answer_card_pages(answer_result, len(answer_paths))) if has_answer_card else "",
                "answer_page_failures": answer_result.get("answer_page_failures") or [],
                "paper_count": len(paper_paths),
                "answer_count": len(answer_paths),
                # 明确告诉前端批改是否成功，便于 UI 展示"批改失败但识别成功"
                "correction_status": correction_info["status"],
                "correction_message": correction_info["message"],
            }

        except HTTPException:
            # 主动抛出的 HTTP 异常（如 400）原样向上，不做额外包装
            raise
        except Exception as e:
            # 内部异常：详细堆栈写日志，给客户端返回通用消息（不泄露内部细节）
            logger.exception("OCR 识别过程中发生异常")
            raise HTTPException(status_code=500, detail="服务器处理异常，请稍后重试")
        finally:
            # ----------------------------------------------------------
            # 无论成功失败，清理本次上传的临时文件
            # 如果业务需要保留（比如做审计），可以改为"仅失败时清理"
            # ----------------------------------------------------------
            _cleanup_files(saved_paths)

    # ============================================================
    # 健康检查
    # ============================================================
    @router.get("/health")
    def health_check():
        """健康检查（用于负载均衡 / K8s probe）"""
        return {
            "status": "healthy",
            "service": "OCR + 本地 Correction Service",
            "engine": config.OCR_ENGINE,
        }

else:
    # ------------------------------------------------------------
    # FastAPI 未安装时的降级：保持模块可导入，调用时报错
    # ------------------------------------------------------------
    router = None

    async def ocr_recognize(*args, **kwargs):
        message = "FastAPI 未安装，请执行 pip install -r requirements.txt"
        logger.error(message)
        raise RuntimeError(message)

    def health_check():
        return {"status": "unavailable", "message": "FastAPI 未安装"}