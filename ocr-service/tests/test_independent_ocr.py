import unittest
from unittest.mock import Mock, patch

import numpy as np

from app.service.ocr.independent_routes import _complete_aliyun_title_lines, recognize_page
from app.service.ocr.page_layout import bind_page_questions

MODULE = "app.service.ocr.independent_routes"


class IndependentOcrTest(unittest.TestCase):
    def setUp(self):
        self.image = np.full((120, 100, 3), 255, dtype=np.uint8)
        self.ocr = Mock()
        self.region = dict(content="题干", options=[], handwriting_text="B", handwriting_status="ok")

    def test_aliyun_title_with_year_and_separate_number_keeps_boundaries(self):
        lines = [(5, 10, 80, 18, "7.题干"), (5, 25, 80, 35, "8.2026年3月"),
                 (5, 37, 40, 44, "0.25是测量读数"), (5, 55, 15, 65, "9."),
                 (30, 55, 90, 65, "题干与题号在同一行"), (5, 75, 80, 85, "10.下一题")]
        block = {"element_list": [{"type": 0, "text": "9.题干与题号在同一行"}],
                 "pos_list": [[{"x": 4, "y": 54}, {"x": 92, "y": 67}]]}
        completed = _complete_aliyun_title_lines(lines, [block])
        self.assertEqual([q["number"] for q in bind_page_questions([], completed, 100, 120)],
                         ["7", "8", "9", "10"])
        self.assertEqual([q["number"] for q in bind_page_questions([], lines, 100, 120)], ["7", "8", "10"])

    def test_aliyun_never_calls_vision(self):
        with patch(f"{MODULE}._aliyun_page", return_value=([{"number": "1", "page_region": (0, 0, 100, 120)}], [])), \
                patch(f"{MODULE}._aliyun_region", return_value=self.region), patch(f"{MODULE}._vision") as vision:
            result, _ = recognize_page("aliyun", self.image, "Math", True, None, self.ocr, lambda *_: "slice", 0)
        self.assertEqual(result[0]["handwriting_source"], "aliyun:crop")
        vision.assert_not_called()

    def test_dashscope_never_calls_aliyun(self):
        with patch(f"{MODULE}._vision_page", return_value=([{"number": "1", "page_region": (0, 0, 100, 120)}], [])), \
                patch(f"{MODULE}._vision_region", return_value=self.region), patch(f"{MODULE}._aliyun") as aliyun:
            result, _ = recognize_page("dashscope", self.image, "Math", True, None, self.ocr, lambda *_: "slice", 0)
        self.assertEqual(result[0]["handwriting_source"], "dashscope:crop")
        aliyun.assert_not_called()

    def test_route_failure_never_falls_back(self):
        with patch(f"{MODULE}._aliyun_page", side_effect=RuntimeError("offline")), patch(f"{MODULE}._vision") as vision:
            with self.assertRaisesRegex(RuntimeError, "offline"):
                recognize_page("aliyun", self.image, "Math", True, None, self.ocr, lambda *_: "slice", 0)
        vision.assert_not_called()

    def test_aliyun_uses_qwen_once_for_an_unconfirmed_question(self):
        questions = [{"number": "1", "page_region": (0, 0, 100, 60)},
                     {"number": "2", "page_region": (0, 60, 100, 120)}]
        fallback = {**self.region, "recognition_source": "qwen"}
        with patch(f"{MODULE}.web_recovery_enabled", return_value=True), \
                patch(f"{MODULE}._aliyun_page", return_value=(questions, [])), \
                patch(f"{MODULE}._aliyun_region", side_effect=lambda _, __, n, *args:
                      self.region if n == "1" else {**self.region, "handwriting_status": "unknown"}), \
                patch("app.service.ocr.recognition_fallback.qwen_region", return_value=fallback) as qwen:
            result, _ = recognize_page("aliyun", self.image, "Math", True, None, self.ocr,
                                       lambda *_: "slice", 0, vision_fallback=True)
        self.assertEqual([q["handwriting_source"] for q in result], ["aliyun:crop", "qwen:crop"])
        qwen.assert_called_once()
        self.assertEqual(qwen.call_args.args[1], "2")
