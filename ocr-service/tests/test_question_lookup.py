import unittest

from app.service.ocr.choice_answers import compare_choice, relabel_solution_steps, translate_answer
from app.service.ocr.local_grading import LocalGradingService, missing_printed_questions
from app.service.ocr.scoring import section_scores
from app.service.ocr.task.reuse import question_fingerprint


class QuestionLookupTest(unittest.TestCase):
    def setUp(self):
        self.old = [{"label": "A", "text": "x + 2"}, {"label": "B", "text": "x - 2"}]
        self.new = [{"label": "A", "text": "x-2"}, {"label": "B", "text": "x+2"}]
        self.question = {"content": "已知 x = 1，以下哪项正确？", "type": "选择题"}

    def test_reordered_choices_match_by_content(self):
        old = {**self.question, "options": self.old}
        new = {**self.question, "options": self.new}
        self.assertEqual(question_fingerprint(old, "Math"), question_fingerprint(new, "Math"))
        key = translate_answer("A", self.old, self.new)
        self.assertEqual(key, "B")
        self.assertEqual(compare_choice("B", key, self.new), "correct")
        self.assertEqual(compare_choice("A", key, self.new), "wrong")
        self.assertEqual(relabel_solution_steps(["所以选A。"], self.old, self.new), ["所以选B。"])

    def test_changed_operand_and_duplicate_contents_are_rejected(self):
        changed = [{"label": "A", "text": "x+3"}, self.old[1]]
        duplicate = [{"label": "A", "text": "x-2"}, self.old[1]]
        self.assertIsNone(translate_answer("A", self.old, changed))
        self.assertIsNone(translate_answer("A", self.old, duplicate))
        self.assertEqual(compare_choice("C", "A", self.old), "ungraded")
        self.assertNotEqual(question_fingerprint({**self.question, "options": changed}, "Math"),
                            question_fingerprint({**self.question, "options": self.old}, "Math"))

    def test_printed_section_count_preserves_missing_questions_for_review(self):
        rules = section_scores([("四、解答题：本题共5小题，共77分", 4)], [(15, 20)])
        placed = {str(number): {"page_index": 2} for number in (15, 16, 18, 19)}
        missing, = missing_printed_questions(placed, rules)
        self.assertEqual(missing["number"], "17")
        self.assertIsNone(missing["crop_path"])
        self.assertIn("得分待定", missing["review_reason"])

    def test_unknown_answer_has_uniform_pending_result(self):
        result, = LocalGradingService().correct_paper([{**self.question, "options": self.old}], "Math")
        self.assertEqual(result["grade_status"], "ungraded")
        self.assertEqual(result["solution_steps"], [])
        self.assertIn("得分待定", result["error_reason"])
