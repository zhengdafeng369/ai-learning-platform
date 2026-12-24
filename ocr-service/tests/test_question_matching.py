"""题号与题型匹配方案的回归测试。"""
import json
import unittest

from app.service.ocr.answer_matching import apply_answer_card, match_answers
from app.service.ocr.choice_answers import normalize_question_type
from app.service.ocr.question_bank import question_hash
from app.service.ocr.question_matching import (
    apply_decision,
    check_number_format,
    decide_match,
    finalize_question_matching,
    infer_question_type,
    normalize_number,
    review_reason_text,
    type_compatible,
    validate_answer_shape,
)
from app.service.ocr.task.assignment_reference import apply_assignment_reference
from app.service.ocr.task.reuse import question_fingerprint


class NumberMatchingTest(unittest.TestCase):
    def test_normalize_number_key(self):
        self.assertEqual(normalize_number("14")["key"], "14")
        self.assertEqual(normalize_number("14.")["key"], "14")
        self.assertEqual(normalize_number("14-1")["key"], "14-1")
        self.assertEqual(normalize_number("14（1）")["key"], "14-1")
        self.assertEqual(normalize_number("14(1)")["key"], "14-1")
        self.assertEqual(normalize_number("14-1-1")["key"], "14-1-1")
        self.assertEqual(normalize_number("14-1")["main"], 14)
        self.assertEqual(normalize_number("14-1")["sub"], 1)

    def test_number_check_ok_missing_duplicate_and_sub(self):
        continuous = [{"number": n, "page_index": 0} for n in (1, 2, 3)]
        self.assertEqual(check_number_format(continuous)["outcome"], "ok")

        missing = [{"number": n, "page_index": 0} for n in (1, 3)]
        result = check_number_format(missing)
        self.assertEqual(result["outcome"], "missing")
        self.assertEqual(result["missing_numbers"], [2])

        duplicate = [{"number": 5, "page_index": 0}, {"number": 5, "page_index": 0}]
        self.assertEqual(check_number_format(duplicate)["outcome"], "duplicate")

        incomplete = [{"number": 14, "page_index": 0, "content": "14. 题干\n(2) 第二问"}]
        self.assertIn("14", check_number_format(incomplete)["incomplete_keys"])

    def test_answer_card_aggregates_sub_question_answers(self):
        questions = [{"number": 14, "content": "14. 题干\n（1）第一问\n（2）第二问"}]
        match_answers(questions, ["14（1）答案一\n14（2）答案二"])
        self.assertEqual(questions[0]["student_answer"], "答案一\n答案二")
        self.assertEqual(questions[0]["answer_sheet_match"]["granularity"], "sub_questions")

    def test_answer_card_sub_hyphen(self):
        questions = [{"number": 14, "content": "14. 题干\n（1）第一问\n（2）第二问"}]
        match_answers(questions, ["14-1 答案一\n14-2 答案二"])
        self.assertEqual(questions[0]["student_answer"], "答案一\n答案二")


class TypeMatchingTest(unittest.TestCase):
    def test_numeric_source_disambiguates_volcengine_and_db(self):
        self.assertEqual(normalize_question_type("2", source="volcengine"), "填空题")
        self.assertEqual(normalize_question_type("2", source="db"), "多选题")
        self.assertEqual(normalize_question_type("2"), "多选题")
        self.assertEqual(normalize_question_type("竖式计算"), "计算题")
        self.assertEqual(normalize_question_type("单项选择"), "单选题")

    def test_type_compatible_matrix(self):
        self.assertEqual(type_compatible("选择", "选择题"), ("type_exact", "选择题"))
        self.assertEqual(type_compatible("单选题", "选择题"), ("type_compatible", "选择题"))
        self.assertEqual(type_compatible("计算题", "解答题"), ("type_compatible", "解答题"))
        self.assertEqual(type_compatible("选择题", "填空题"), ("type_conflict", "选择题"))
        self.assertEqual(type_compatible("未知", "填空题"), ("type_from_reference", "填空题"))
        self.assertEqual(type_compatible("未知", "未知"), ("type_unknown", "未知"))

    def test_validate_answer_shape(self):
        self.assertEqual(validate_answer_shape("单选题", "AB")[1], "invalid_choice_response")
        self.assertEqual(validate_answer_shape("单选题", "a")[0], "A")
        self.assertIsNone(validate_answer_shape("多选题", "AC")[1])
        self.assertIsNone(validate_answer_shape("判断题", "√")[1])
        self.assertEqual(validate_answer_shape("判断题", "也许")[1], "invalid_judge_response")
        self.assertIsNone(validate_answer_shape("填空题", "任意文本")[1])

    def test_decide_match_matrix(self):
        matched = decide_match(number_match=True, type_outcome="type_exact", content_match=True)
        self.assertEqual(matched["outcome"], "matched")
        override = decide_match(number_match=True, type_outcome="type_conflict", content_match=True)
        self.assertEqual(override["outcome"], "matched_type_overridden")
        conflict = decide_match(number_match=True, type_outcome="type_conflict", content_match=False)
        self.assertEqual(conflict["review_reason"], "type_conflict")
        shifted = decide_match(number_match=False, type_outcome="type_compatible", content_match=True)
        self.assertEqual(shifted["review_reason"], "number_shift_suspected")
        option = decide_match(number_match=True, type_outcome="type_exact", option_match=False)
        self.assertEqual(option["review_reason"], "option_mismatch")

    def test_infer_question_type_and_finalize(self):
        question = {"number": 1, "type": "未知", "content": "下列说法正确的是",
                    "options": [{"label": "A", "text": "甲"}, {"label": "B", "text": "乙"}]}
        self.assertEqual(infer_question_type(question), ("选择题", "rule"))
        invalid_judge = {"number": 2, "type": "判断题", "content": "判断正误", "student_answer": "也许"}
        finalize_question_matching([question, invalid_judge])
        self.assertEqual(question["type"], "选择题")
        self.assertEqual(question["type_source"], "rule")
        self.assertEqual(invalid_judge["student_answer"], "")
        self.assertEqual(invalid_judge["review_reason_code"], "invalid_judge_response")
        self.assertIn("判断题", invalid_judge["review_reason"])

    def test_question_hash_normalizes_type_aliases(self):
        stem = "已知函数 f(x)=x^2+2x+1，求它的最小值。"
        options = []
        first = question_hash({"type": "解答", "content": stem, "options": options}, "JHighSchool_Math")
        second = question_hash({"type": "解答题", "content": stem, "options": options}, "JHighSchool_Math")
        self.assertTrue(first)
        self.assertEqual(first, second)
        self.assertEqual(question_hash({"type": "未知", "content": stem}, "JHighSchool_Math"), "")
        old_choice = {"type": "选择", "content": "已知 x = 1，以下哪项正确？",
                      "options": [{"label": "A", "text": "x + 2"}, {"label": "B", "text": "x - 2"}]}
        new_choice = {**old_choice, "type": "选择题"}
        self.assertEqual(question_fingerprint(old_choice, "Math"), question_fingerprint(new_choice, "Math"))

    def test_review_reason_code_maps_to_chinese(self):
        question = {}
        apply_decision(question, {"outcome": "needs_review", "review_reason": "type_conflict",
                                  "grading_route": "review"})
        self.assertEqual(question["review_reason_code"], "type_conflict")
        self.assertIn("题型", question["review_reason"])
        self.assertEqual(question["matching"]["decision"]["review_reason"], "type_conflict")
        self.assertIn("题号", review_reason_text("number_shift_suspected"))

    def test_model_type_fallback_high_and_low_confidence(self):
        high = {"number": 3, "type": "未知", "content": "结合上述内容，谈谈你的理解"}
        low = {"number": 4, "type": "未知", "content": "请结合上下文谈谈看法"}
        classifier = lambda q: ({"type": "解答题", "confidence": 0.92, "reason": "证明题"}
                                if q["number"] == 3 else
                                {"type": "填空题", "confidence": 0.4, "reason": "证据不足"})
        finalize_question_matching([high, low], allow_model_fallback=True, model_classifier=classifier)
        self.assertEqual(high["type"], "解答题")
        self.assertEqual(high["type_source"], "model")
        self.assertEqual(high["matching"]["type"]["model_confidence"], 0.92)
        self.assertEqual(low["type"], "未知")
        self.assertEqual(low["match_outcome"], "needs_review")
        self.assertEqual(low["review_reason_code"], "type_unknown")
        self.assertEqual(low["matching"]["decision"]["grading_route"], "review")
        self.assertEqual(low["matching"]["type"]["model_confidence"], 0.4)


class _FakeResult:
    def __init__(self, value):
        self.value = value

    def scalar(self):
        return self.value


class _FakeDb:
    def __init__(self, draft):
        self.draft = json.dumps(draft, ensure_ascii=False)

    def execute(self, *_args, **_kwargs):
        return _FakeResult(self.draft)


class AssignmentReferenceTest(unittest.TestCase):
    def setUp(self):
        self.blueprint = {
            "rows": [
                {"id": 1, "type": "选择题", "score": 3},
                {"id": 2, "type": "填空题", "score": 4},
                {"id": 3, "type": "解答题", "score": 6},
                {"id": 5, "type": "选择题", "score": 3},
            ],
            "items": [
                {"id": 1, "exercise": {"stem": "下列各数中，是无理数的是", "choices": ["0", "1", "√2", "2"], "answer": "√2"}},
                {"id": 2, "exercise": {"stem": "已知三角形内角和为多少度", "choices": [], "answer": "180"}},
                {"id": 3, "exercise": {"stem": "计算下列各式的值并写出完整解答过程", "choices": [], "answer": "解答内容"}},
                {"id": 5, "exercise": {"stem": "下列关于函数的说法正确的是", "choices": ["甲", "乙", "丙", "丁"], "answer": "甲"}},
            ],
        }
        self.db = _FakeDb({"blueprint": self.blueprint})

    def test_number_match_option_translation(self):
        question = {"number": 1, "type": "选择", "content": "1. 下列各数中，是无理数的是",
                    "options": [{"label": "A", "text": "√2"}, {"label": "B", "text": "0"},
                                {"label": "C", "text": "1"}, {"label": "D", "text": "2"}]}
        apply_assignment_reference(self.db, 1, [question])
        self.assertEqual(question["published_answer"], "A")
        self.assertEqual(question["type"], "选择题")
        self.assertEqual(question["type_source"], "reference")
        self.assertEqual(question["match_outcome"], "matched")

    def test_type_conflict_with_content_match_overrides_type(self):
        question = {"number": 2, "type": "选择", "content": "2. 已知三角形内角和为多少度",
                    "options": [{"label": "A", "text": "180"}, {"label": "B", "text": "90"}]}
        apply_assignment_reference(self.db, 1, [question])
        self.assertEqual(question["type"], "填空题")
        self.assertEqual(question["published_answer"], "180")
        self.assertEqual(question["match_outcome"], "matched_type_overridden")
        self.assertEqual(question["matching"]["type"]["compat"], "type_conflict")

    def test_number_shift_is_candidate_only(self):
        question = {"number": 9, "type": "解答", "content": "9. 计算下列各式的值并写出完整解答过程"}
        apply_assignment_reference(self.db, 1, [question])
        self.assertNotIn("published_answer", question)
        self.assertIn("疑似题号偏移", question["review_reason"])
        self.assertEqual(question["match_outcome"], "needs_review")
        self.assertEqual(question["matching"]["reference"]["matched_by"], "content")

    def test_option_mismatch_stays_review(self):
        question = {"number": 5, "type": "选择", "content": "5. 下列关于函数的说法正确的是",
                    "options": [{"label": "A", "text": "完全不同甲"}, {"label": "B", "text": "完全不同乙"}]}
        apply_assignment_reference(self.db, 1, [question])
        self.assertNotIn("published_answer", question)
        self.assertIn("选项", question["review_reason"])
        self.assertEqual(question["match_outcome"], "needs_review")

    def test_type_conflict_uses_model_fallback_when_allowed(self):
        question = {"number": 5, "type": "解答", "content": "5. 下列关于函数的说法正确的是",
                    "options": [{"label": "A", "text": "完全不同甲"}, {"label": "B", "text": "完全不同乙"}]}
        apply_assignment_reference(
            self.db, 1, [question], allow_model_fallback=True,
            model_classifier=lambda _q: {"type": "选择题", "confidence": 0.9},
        )
        self.assertEqual(question["matching"]["type"]["compat"], "type_compatible")
        self.assertEqual(question["matching"]["type"]["model_confidence"], 0.9)
        self.assertEqual(question["review_reason_code"], "option_mismatch")


class AnswerCardShapeTest(unittest.TestCase):
    def test_invalid_judge_answer_is_not_trusted(self):
        questions = [{"number": 1, "type": "判断题"}]
        apply_answer_card(questions, ["1. 也许"], "local")
        self.assertEqual(questions[0]["student_answer"], "")
        self.assertEqual(questions[0]["answer_sheet_match"]["outcome"], "invalid_judge_response")


if __name__ == "__main__":
    unittest.main()
