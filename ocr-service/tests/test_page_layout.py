import unittest
from types import SimpleNamespace
from unittest.mock import Mock

from app.service.ocr.page_layout import bind_page_questions, REVIEW
from app.service.ocr.task.grading import grade_new_questions
from app.service.ocr.task.normalize import normalize_questions


class PageLayoutTest(unittest.TestCase):
    def setUp(self):
        self.lines = [
            (20, 100, 200, 120, "1.(1-3i)²="),
            (560, 105, 930, 125, "8.已知f(x)是偶函数"),
            (30, 130, 220, 150, "A.-8+6i B.-8-6i"),
            (560, 140, 920, 160, "A.a=-2 B.a=-4"),
            (20, 175, 470, 195, "2.已知集合A"),
            (560, 205, 950, 225, "9.已知两个圆"),
        ]

    def test_overlapping_rows_stay_in_their_own_columns(self):
        questions = bind_page_questions([], self.lines, 1000, 300, 500)
        first, _, eighth, _ = questions
        self.assertEqual(first["page_region"], (0, 97, 500, 172))
        self.assertEqual(eighth["page_region"], (500, 102, 1000, 202))
        self.assertEqual(first["content"], "(1-3i)²=")
        self.assertEqual(eighth["content"], "已知f(x)是偶函数")
        self.assertEqual(first["options"][1]["text"], "-8-6i")

    def test_cross_column_conflict_survives_normalization(self):
        crossing_line = (100, 127, 850, 145, "一条横跨两栏的错误识别行")
        questions = bind_page_questions([], [*self.lines, crossing_line], 1000, 300, 500)
        self.assertEqual([q["number"] for q in questions if q.get("review_reason") == REVIEW], ["1", "8"])
        for question in questions:
            question.setdefault("page_region", None)
        first, second, eighth, _ = normalize_questions(questions)
        self.assertEqual([first["number"], second["number"], eighth["number"]], [1, 2, 8])
        self.assertIsNone(first["page_region"])
        self.assertIsNone(eighth["page_region"])
        self.assertNotIn("review_reason", second)

    def test_conflict_cannot_be_graded_with_a_saved_answer(self):
        db = Mock()
        model = Mock()
        practice = SimpleNamespace(id=1, student_code="student", tenant_id=None)
        question = {"number": 8, "global_id": "p0_i0_q8", "page_index": 0,
                    "review_reason": REVIEW, "type": "选择题", "student_answer": "D"}
        records = grade_new_questions(db, practice, model, [question], "Math", "Math",
                                      matches={0: SimpleNamespace(answer="D")})
        self.assertEqual(records[0][4], "ungraded")
        self.assertIsNone(records[0][5])
        model.correct_paper.assert_not_called()
        model.compare_answers_with_ai.assert_not_called()

    def test_structured_block_in_another_column_requires_review(self):
        block = {"number": "1", "position": {"x": 580, "width": 400}}
        first, *_ = bind_page_questions([block], self.lines, 1000, 300, 500)
        self.assertEqual(first["review_reason"], REVIEW)
        self.assertNotIn("page_region", first)


if __name__ == "__main__":
    unittest.main()
