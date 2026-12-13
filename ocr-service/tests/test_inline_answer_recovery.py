import unittest
from unittest.mock import Mock, patch

import numpy as np

from app.service.ocr.task.answer_recovery import recover_inline_answers


MODULE = "app.service.ocr.task.answer_recovery"


class InlineAnswerRecoveryTests(unittest.TestCase):
    def test_only_unresolved_tiles_reach_qwen_with_their_own_reference(self):
        questions = [
            {"number": "3", "page_index": 0, "content": "试题三", "type": "解答题",
             "crop_path": "first.png", "original_display_content": "电子版试题三", "published_answer": "仅供后续批改"},
            {"number": "4", "page_index": 0, "content": "试题四", "type": "解答题", "crop_path": "second.png"},
        ]
        correction = Mock()
        correction.supports_image_transcription.return_value = True
        correction.transcribe_answer_images.return_value = {
            "T1": {"number": "3", "status": "ok", "answer": "（1）40%；（2）3.56×10⁴；（3）B、D"},
            "T2": {"number": "9", "status": "blank", "answer": ""},
        }
        ocr = Mock()
        ocr._safe_imread.return_value = np.zeros((30, 40, 3), dtype=np.uint8), False
        ocr._encode_crop_to_base64.return_value = "data:image/png;base64,mock"
        with patch(f"{MODULE}.web_recovery_enabled", return_value=True), \
                patch(f"{MODULE}.qwen_regions", return_value={}) as qwen:
            recover_inline_answers(questions, "SHighSchool_Chemistry", correction, ocr, Mock())

        sent = correction.transcribe_answer_images.call_args.args[0]
        self.assertEqual([(tile, number, reference) for tile, number, reference, _ in sent],
                         [("T1", "3", "电子版试题三"), ("T2", "4", "")])
        self.assertEqual([number for number, _ in qwen.call_args.args[0]], ["4"])
        self.assertIn("3.56×10⁴", questions[0]["student_answer"])
        self.assertEqual(questions[1]["handwriting_status"], "unreadable")
        self.assertTrue(questions[1]["answer_unconfirmed"])

    def test_verified_blank_is_distinct_from_missing_crop(self):
        questions = [
            {"number": "1", "content": "试题一", "crop_path": "first.png"},
            {"number": "2", "content": "原卷补题", "restored_from_reference": True},
        ]
        correction = Mock()
        correction.supports_image_transcription.return_value = True
        correction.transcribe_answer_images.return_value = {
            "T1": {"number": "1", "status": "blank", "answer": ""},
        }
        ocr = Mock()
        ocr._safe_imread.return_value = np.zeros((30, 40, 3), dtype=np.uint8), False
        ocr._encode_crop_to_base64.return_value = "data:image/png;base64,mock"
        with patch(f"{MODULE}.web_recovery_enabled", return_value=False):
            recover_inline_answers(questions, "Math", correction, ocr, Mock())

        self.assertEqual(questions[0]["handwriting_status"], "blank")
        self.assertFalse(questions[0]["answer_unconfirmed"])
        self.assertEqual(questions[1]["handwriting_status"], "unreadable")
        self.assertTrue(questions[1]["answer_unconfirmed"])
