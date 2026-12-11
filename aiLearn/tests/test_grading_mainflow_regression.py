"""Local regression tests. Provider calls are mocked and MySQL is opt-in via a local socket."""
import json
import os
from pathlib import Path
from types import SimpleNamespace
from uuid import uuid4
import unittest
from unittest.mock import Mock, patch

from sqlalchemy import create_engine, text
from sqlalchemy.orm import Session

from app.service.ocr.aliyun_vision.helpers import apply_answer_card
from app.service.ocr.ocr_service import OCRService
from app.service.ocr.task.grading import grade_new_questions
from app.service.ocr.task.recognition_feedback import _match_feedback_card, process_feedback
from app.service.ocr.task.rerun import rerun_slice
from app.service.ocr.task.status import set_completed


class GradingMainflowTest(unittest.TestCase):
    def test_feedback_card_uses_all_question_numbers(self):
        questions = [SimpleNamespace(id=1, question_no=5), SimpleNamespace(id=2, question_no=5)]
        answer = _match_feedback_card(questions, 1, ["5. B"])
        self.assertIsNone(answer["student_answer"])
        self.assertEqual(answer["answer_sheet_match"]["outcome"], "paper_number_conflict")
        answer = _match_feedback_card(questions[:1], 1, ["5. B"])
        self.assertEqual(answer["student_answer"], "B")

    def test_duplicate_answer_card_number_is_not_graded_as_blank(self):
        questions = [
            {"number": number, "global_id": f"q{number}", "type": "填空题",
             "content": "填写计算结果。", "published_answer": "5"}
            for number in (1, 2)
        ]
        apply_answer_card(questions, ["1.\n2. 5", "2. 6"], "baidu")
        model = Mock()
        model.correct_paper.return_value = []
        model.classify_complexity.return_value = {}
        db = Mock()
        db.execute.return_value.lastrowid = 4
        practice = SimpleNamespace(id=2, student_code="student", tenant_id=None)

        records = grade_new_questions(db, practice, model, questions, "JHighSchool_Math", "Math")

        self.assertEqual([record[4] for record in records], ["blank", "ungraded"])
        self.assertIn("重号", questions[1]["ocr_diagnostic"])

    def test_active_single_question_rerun_without_feedback_falls_through(self):
        db = Mock()
        practice = SimpleNamespace(id=10, rerun_question_id=20, student_code="student", update_time="current")
        db.execute.return_value.first.side_effect = [
            None,
            SimpleNamespace(status=1, rerun_question_id=20, update_time=practice.update_time),
        ]

        self.assertFalse(process_feedback(db, practice, Mock()))
        db.rollback.assert_called_once()

    def test_card_page_failure_keeps_later_match(self):
        settings = SimpleNamespace(ocr_route="baidu")
        with patch.object(OCRService, "_safe_imread", return_value=(object(), None)), patch(
            "app.service.ocr.recognition_fallback.read_card_with_fallback",
            side_effect=["1. A", OSError("simulated OCR failure"), "3. C"],
        ) as read:
            result = OCRService._recognize_with_aliyun(
                ["page-1", "page-2", "page-3"], "Math", split_questions=False, runtime_settings=settings,
            )
        questions = [{"number": number} for number in (1, 2, 3)]
        apply_answer_card(questions, result["answer_pages"], result["engine"])
        self.assertEqual(read.call_count, 3)
        self.assertEqual(result["answer_page_failures"], [{"page": 2, "reason": "OSError"}])
        self.assertTrue(questions[1]["answer_unconfirmed"])
        self.assertEqual(questions[2]["student_answer"], "C")

    def test_unreadable_answer_with_known_key_stays_ungraded(self):
        question = {
            "number": 1, "global_id": "q1", "type": "问答题", "content": "说明原因。",
            "student_answer": "残缺文本", "handwriting_status": "unreadable",
        }
        model = Mock()
        model.classify_complexity.return_value = {}
        db = Mock()
        db.execute.return_value.lastrowid = 4
        practice = SimpleNamespace(id=2, student_code="student", tenant_id=None)
        source = SimpleNamespace(answer="参考答案", solution_steps=None, same_practice=True, previous_knowledge=[])
        records = grade_new_questions(db, practice, model, [question], "JHighSchool_Math", "Math", matches={0: source})
        self.assertEqual(records[0][4:6], ("ungraded", None))
        model.compare_written.assert_not_called()
        model.correct_paper.assert_not_called()

    def test_rerun_identity_mismatch_keeps_question_and_answer(self):
        db = Mock()
        fixture = SimpleNamespace(id=20, page_no=1, question_no=1, has_card=True, type=5,
                                  student_answer="原作答", figure_paths=None, content="已保存的题干")
        db.execute.return_value.first.return_value = fixture
        db.execute.return_value.scalars.return_value.all.return_value = ["local-paper"]
        practice = SimpleNamespace(id=10, rerun_question_id=20, student_code="student",
                                   subject="JHighSchool_Math", graded_before=True)
        with patch.object(OCRService, "_safe_imread", return_value=(object(), None)), patch(
            "app.service.ocr.task.rerun.read_question_with_fallback",
            return_value={"type": "问答题", "options": [], "content": "不同的题干"},
        ), patch("app.service.ocr.task.rerun.lock_active_claim"), patch(
            "app.service.ocr.task.rerun.record_grading_source"
        ), patch("app.service.ocr.task.rerun.DeepSeekCorrectionService") as model:
            rerun_slice(db, practice, Mock())
        statements = [str(call.args[0]).strip() for call in db.execute.call_args_list]
        self.assertTrue(any(statement.startswith("UPDATE t_practice SET status=") for statement in statements))
        self.assertFalse(any(statement.startswith(("UPDATE t_question", "DELETE FROM t_student_answer",
                                                  "INSERT INTO t_student_answer")) for statement in statements))
        db.commit.assert_called_once()
        model.assert_not_called()


@unittest.skipUnless(os.getenv("AILEARN_TEST_MYSQL_SOCKET"), "requires an explicitly isolated local MySQL socket")
class LocalQuotaRegressionTest(unittest.TestCase):
    def test_partial_and_unverified_release_and_completed_debits_only_once(self):
        from sqlalchemy.engine import URL

        root = Path(os.environ["AILEARN_TEST_JAVA_ROOT"])
        socket = os.environ["AILEARN_TEST_MYSQL_SOCKET"]
        server_url = URL.create("mysql+pymysql", username="root", query={"unix_socket": socket})
        server = create_engine(server_url)
        self.addCleanup(server.dispose)
        schema = "ailearn_regression_" + uuid4().hex
        with server.begin() as db:
            db.execute(text(f"CREATE DATABASE {schema}"))

        def drop_schema():
            with server.begin() as db:
                db.execute(text(f"DROP DATABASE {schema}"))

        self.addCleanup(drop_schema)
        engine = create_engine(server_url.set(database=schema))
        self.addCleanup(engine.dispose)
        with engine.begin() as db:
            for ddl in (
                """CREATE TABLE t_practice (id BIGINT PRIMARY KEY, status INT, student_code VARCHAR(30),
                   student_score DECIMAL(10,2), correct_count INT, wrong_count INT, blank_count INT,
                   failed_pages VARCHAR(50), total_score DECIMAL(10,2), rerun_question_id BIGINT,
                   error_msg TEXT, grading_claim VARCHAR(40), grading_heartbeat_at DATETIME,
                   graded_before INT, finish_time DATETIME, update_time DATETIME, deleted INT DEFAULT 0)""",
                "CREATE TABLE t_question (id BIGINT PRIMARY KEY, exam_activity_id BIGINT, deleted INT, score DECIMAL(10,2))",
                """CREATE TABLE t_student_answer (question_id BIGINT, exam_activity_id BIGINT, student_code VARCHAR(30),
                   grade_status VARCHAR(20), obtain_score DECIMAL(10,2))""",
                """CREATE TABLE t_practice_grading_source (id BIGINT AUTO_INCREMENT PRIMARY KEY, practice_id BIGINT,
                   source_kind VARCHAR(24), details JSON)""",
                """CREATE TABLE t_package_usage (id VARCHAR(36) PRIMARY KEY, practice_id BIGINT, feature VARCHAR(24),
                   state VARCHAR(12), created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP)""",
            ):
                db.execute(text(ddl))
            for statement in (root / "sql/grade_quota_settlement.sql").read_text().split(";"):
                if statement.strip():
                    db.execute(text(statement))
        with Session(engine) as db:
            for pid, coverage_unknown in ((11, False), (12, True), (13, False), (14, False)):
                db.execute(text("INSERT INTO t_practice (id,status,student_code) VALUES (:pid,1,'test')"), {"pid": pid})
                db.execute(text("INSERT INTO t_question VALUES (:id,:id,0,1)"), {"id": pid})
                db.execute(text("INSERT INTO t_student_answer VALUES (:id,:id,'test',:grade,:score)"),
                           {"id": pid, "grade": "ungraded" if pid == 11 else "correct", "score": None if pid == 11 else 1})
                events = [{"missing_questions_unverified": coverage_unknown}]
                if pid == 14:
                    events.append({"source": "answer_sheet", "result": "page_failed", "page": 2})
                db.execute(text("INSERT INTO t_practice_grading_source (practice_id,source_kind,details) VALUES (:id,'full_ocr',:details)"),
                           {"id": pid, "details": json.dumps({"reference_completion": events})})
                for ordinal in range(2 if pid == 13 else 1):
                    db.execute(text("INSERT INTO t_package_usage (id,practice_id,feature,state) VALUES (:key,:id,'GRADING','RESERVED')"),
                               {"key": f"{pid}-{ordinal}", "id": pid})
            db.commit()
            for pid in (11, 12, 13, 14):
                set_completed(db, pid, 0 if pid == 11 else 1, 0, declared_total=1)
            db.execute(text("INSERT INTO t_package_usage (id,practice_id,feature,state) VALUES ('13-retry',13,'GRADING','RESERVED')"))
            set_completed(db, 13, 1, 0, declared_total=1)
            states = db.execute(text("SELECT practice_id,state FROM t_package_usage ORDER BY practice_id,state")).all()
            self.assertEqual(states, [
                (11, "RELEASED"), (12, "RELEASED"), (13, "DONE"), (13, "RELEASED"), (13, "RELEASED"), (14, "RELEASED"),
            ])
