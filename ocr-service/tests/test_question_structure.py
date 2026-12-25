"""Shared number/type/subquestion structure used by image and Word/PDF paths."""
import json
import unittest

from app.service.ocr.question_matching import (
    apply_question_structure,
    extract_subquestion_nodes,
)
from app.service.ocr.task.assignment_reference import _lookup_reference, _number_index
from app.service.ocr.task.normalize import normalize_questions
from app.service.ocr.task.reuse import paper_snapshot


class QuestionStructureTest(unittest.TestCase):
    def test_volcano_fast_path_keeps_number_and_builds_child_keys(self):
        raw = [{
            "number": 14, "type": "解答", "page_region": True,
            "content": "14. 已知函数。\n(1) 求导数。\n(2) 求最小值。",
        }]
        result = normalize_questions(raw)[0]
        self.assertEqual(result["number"], 14)
        self.assertEqual(result["number_key"], "14")
        self.assertEqual(result["number_source"], "printed")
        self.assertEqual(result["type"], "解答题")
        self.assertEqual([q["number_key"] for q in result["sub_questions"]], ["14-1", "14-2"])
        self.assertEqual(result["matching"]["number"]["key"], "14")

    def test_inline_parentheses_in_formula_are_not_subquestions(self):
        self.assertEqual(extract_subquestion_nodes("1", "1. 函数 f(1)+f(2) 的值"), [])
        nodes = extract_subquestion_nodes("3", "3. 计算\n(1) 1+1\n(2) 2+2")
        self.assertEqual(nodes[0]["content"], "1+1")
        self.assertEqual(nodes[1]["number_key"], "3-2")

    def test_document_question_uses_shared_structure(self):
        question = {"no": 7, "type": "解答题", "stem": "7. 回答：\n(1) 甲\n(2) 乙", "number": 7}
        apply_question_structure(question, content=question["stem"], type_source="rule")
        self.assertEqual(question["number_key"], "7")
        self.assertEqual(question["number_source"], "printed")
        self.assertEqual(question["type_source"], "rule")
        self.assertEqual([node["number_key"] for node in question["sub_questions"]], ["7-1", "7-2"])


class DocumentReferenceNumberTest(unittest.TestCase):
    def test_exercise_printed_number_wins_over_sequential_row_id(self):
        rows = {1: {"id": 1, "type": "解答题", "score": 10}}
        items = {1: {"id": 1, "number": 7, "stem": "7. 计算下列各式的值并写出完整解答过程",
                     "choices": [], "answer": "42"}}
        numbered = _number_index(rows, items)
        question = {"number": 7, "type": "解答", "content": "7. 计算下列各式的值并写出完整解答过程"}
        row, item, matched_by = _lookup_reference(rows, items, question, numbered=numbered)
        self.assertIs(row, rows[1])
        self.assertEqual(item["answer"], "42")
        self.assertEqual(matched_by, "number")

    def test_paper_snapshot_keeps_scope_aware_identity(self):
        result = {
            "success": True, "engine": "local", "failed_pages": [],
            "questions": [{"number": 21, "number_key": "21", "question_key": "p2-a-q21",
                           "scope_key": "p2-a", "scope_path": [{"kind": "part", "ordinal": 2},
                                                               {"kind": "passage", "label": "A"}],
                           "type": "选择题", "content": "21. English question"}],
        }
        snapshot = json.loads(paper_snapshot(result))
        question = snapshot["questions"][0]
        self.assertEqual(question["question_key"], "p2-a-q21")
        self.assertEqual(question["scope_key"], "p2-a")
        self.assertEqual(question["scope_path"][1]["label"], "A")


if __name__ == "__main__":
    unittest.main()
