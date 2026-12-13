"""Regression fixtures for duplicated numbers and batched vision, without provider calls."""
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase
from unittest.mock import Mock, patch

import numpy as np

from app.service.ocr.inline_structures import attach_structures
from app.service.ocr.task.reuse import remove_duplicate_page_questions
from app.service.ocr.page_question_merge import merge_page_questions, original_number_for_page
from app.service.ocr.recognition_fallback import merge_vision_question, question_needs_vision, qwen_regions


class AcceptanceOcrRegressionTest(TestCase):
    def test_duplicate_images_keep_the_successful_copy_and_other_pages(self):
        with TemporaryDirectory() as directory:
            paths = [Path(directory) / f"page-{index}" for index in range(3)]
            for path, content in zip(paths, (b"same", b"different", b"same")):
                path.write_bytes(content)
            questions = [
                {"page_index": index, "content": f"OCR attempt {index}"}
                for index in range(3)
            ]
            kept, events = remove_duplicate_page_questions(paths, questions, [1])
        self.assertEqual(kept, questions[1:])
        self.assertEqual(events, [
            {"source": "paper_upload", "result": "duplicate_page_skipped", "page": 1, "retained_page": 3}
        ])

    def test_distinct_printed_questions_retain_each_crop_and_rerun_identity(self):
        def item(page, text):
            return {"number": "1", "original_number": "1", "page_index": page, "content": text,
                    "type": "填空题", "crop_path": f"page{page}.png"}
        merged = merge_page_questions([item(0, "碘的平衡浓度"), item(1, "甲烷的平衡浓度")])
        self.assertEqual(set(merged), {"1001", "2001"})
        self.assertEqual(merged["1001"]["crop_path"], "page0.png")
        self.assertEqual(merged["2001"]["crop_path"], "page1.png")
        self.assertEqual(original_number_for_page(2001, 2, merged["2001"]["global_id"]), 1)
        self.assertEqual(set(merge_page_questions([item(0, "同一道题"), item(1, "同一道题")])), {"1"})

    def test_batch_rejects_wrong_printed_number_and_unverified_tile(self):
        def material(number):
            return {"number": number, "complete": True, "stem": "求反应速率", "options": [],
                    "answer": "5", "status": "ok"}
        crops = [(str(i), np.zeros((48, 100, 3), dtype=np.uint8)) for i in range(1, 5)]
        service = Mock()
        with patch("app.service.ocr.recognition_fallback.request_json", side_effect=[
                {"T1": material(1), "T2": material(2), "T3": material(99), "T4": material(4)},
                {"verified_tiles": ["T1", "T2", "T3"]}]) as request:
            self.assertEqual(set(qwen_regions(crops, True, None, service)), {"1", "2"})
        self.assertEqual(request.call_count, 2)

    def test_blank_mark_is_rechecked_and_conflict_is_retained(self):
        question = {"type": "单选题", "content": "请选择", "handwriting_status": "blank",
                    "options": [{"label": "A", "text": "甲"}, {"label": "B", "text": "乙"}]}
        self.assertTrue(question_needs_vision(question, True))
        merge_vision_question(question, {"content": "请选择", "options": question["options"],
                                        "handwriting_text": "B", "handwriting_status": "ok"}, True)
        self.assertEqual(question["student_answer"], "B")
        question.update(student_answer="", handwriting_text="", handwriting_status="blank")
        merge_vision_question(question, {"content": "请选择", "options": question["options"],
                                        "choice_mark_conflict": True, "handwriting_status": "conflict"}, True)
        self.assertTrue(question["answer_unconfirmed"])
        self.assertTrue(question["choice_mark_conflict"])

    def test_inline_structures_crop_each_reference_once_and_reject_bad_index(self):
        pixels = np.zeros((100, 100, 3), dtype=np.uint8)
        material = {"content": "[[structure:0]] 与 [[structure:0]]",
                    "structures": [{"box": [100, 100, 900, 800], "description": "五元环，一个双键"}]}
        save = Mock(return_value="structure.png")
        self.assertEqual(attach_structures(material, pixels, save)["figure_paths"], ["structure.png"])
        self.assertEqual(save.call_args.args[1].shape, (70, 80, 3))
        with self.assertRaises(ValueError):
            attach_structures({**material, "content": "[[structure:1]]"}, pixels, save)
