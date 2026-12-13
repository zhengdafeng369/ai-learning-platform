"""Local geometry regressions for the answer-card parser and matcher."""
import unittest

import numpy as np

from app.service.ocr.aliyun_vision.helpers import apply_answer_card
from app.service.ocr.answer_card_layout import spatial_card_text


class AnswerCardLayoutTest(unittest.TestCase):
    def read(self, lines):
        return spatial_card_text(np.zeros((1000, 1500, 3), dtype=np.uint8), lines)

    def test_single_column_excludes_instructions_and_preserves_continuation(self):
        text = self.read([
            (110, 100, 850, 120, "1. 答题前核对姓名"),
            (110, 250, 700, 270, "13. (1)(4分)第一问答案"),
            (120, 310, 500, 330, "2. 这是上一问的列举"),
            (130, 380, 550, 400, "(2)(4分)第二问答案"),
            (110, 470, 800, 490, "14. (5分)下一题"),
        ])
        questions = [{"number": number} for number in (1, 2, 13, 14)]
        apply_answer_card(questions, [text], "local")
        self.assertEqual(
            [q["student_answer"] for q in questions],
            ["", "", "（1）第一问答案 2. 这是上一问的列举 (2)第二问答案", "下一题"],
        )

    def test_double_column_and_unequal_three_columns(self):
        for regions in ([(90, 610), (810, 1380)],
                        [(85, 440), (485, 840), (910, 1420)]):
            with self.subTest(regions=regions):
                rows = [(90, 90, 420, 110, "2. 答题说明")]
                expected = []
                for column, (left, right) in enumerate(regions):
                    number = column * 2 + 4
                    rows.extend([
                        (left, 200, right, 225, f"{number}. (4分)栏目甲{number}"),
                        (left + 8, 270, right - 10, 290, f"续写{number}"),
                        (left, 500, right, 525, f"{number + 1}. (5分)栏目乙{number + 1}"),
                    ])
                    expected.extend([f"{number}. 栏目甲{number} 续写{number}",
                                     f"{number + 1}. 栏目乙{number + 1}"])
                self.assertEqual(self.read(rows).splitlines(), expected)

    def test_choice_only_requires_explicit_marks_and_valid_selection(self):
        text = self.read([
            (100, 180, 450, 202, "1 [A] [B√] [C] [D]"),
            (100, 220, 450, 242, "2 [A] [B] [C] [D]"),
            (100, 260, 450, 282, "3 [A√] [B√] [C] [D]"),
            (100, 300, 450, 322, "D C C D C"),
        ])
        questions = [{"number": number, "type": "单选题"} for number in (1, 2, 3)]
        apply_answer_card(questions, [text], "local")
        self.assertEqual([q["student_answer"] for q in questions], ["B", "", ""])
        self.assertEqual(questions[2]["answer_sheet_match"]["outcome"], "invalid_choice_response")
        self.assertTrue(questions[2]["answer_unconfirmed"])


if __name__ == "__main__":
    unittest.main()
