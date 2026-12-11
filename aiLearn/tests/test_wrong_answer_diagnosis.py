import json
import unittest
from unittest.mock import patch

import requests

from app.service.ocr.deepseek_correction_service import DeepSeekCorrectionService


class WrongAnswerDiagnosisTest(unittest.TestCase):
    def test_model_receives_actual_work_and_reference_steps(self):
        question = {"number": 10, "content": "在耗时相同时，选择运输费用最低的方案。",
                    "student_answer": "方案甲", "handwriting_text": "甲 150 元，乙 140 元。我选费用较高的甲。"}
        reference = {"grade_status": "wrong", "standard_answer": "方案乙", "solution_steps": ["140 < 150，选乙。"]}
        reason = "作答写了「选费用较高的甲」，把费用最低看成了最高。140 元小于 150 元，应选乙。"
        service = DeepSeekCorrectionService()
        service.available = True
        with patch.object(service, "_call_deepseek", return_value=json.dumps({"reason": reason})) as call:
            result = service.explain_wrong_answer(question, reference, "Math")

        evidence = json.loads(call.call_args.args[0].rsplit("\n", 1)[-1])
        self.assertEqual(evidence["handwriting"], question["handwriting_text"])
        self.assertEqual(evidence["reference_steps"], reference["solution_steps"])
        self.assertEqual(call.call_args.kwargs["stage"], "wrong_answer_diagnosis")
        self.assertEqual(result, {**reference, "error_reason": reason})

    def test_generic_or_failed_diagnosis_explains_evidence_limit(self):
        question = {"number": 2, "content": "计算二的平方。", "student_answer": "B", "handwriting_text": "B"}
        reference = {"grade_status": "wrong", "standard_answer": "C", "solution_steps": ["2×2=4，对应选项 C。"]}
        service = DeepSeekCorrectionService()
        service.available = True
        for response in ('{"reason":"与标准答案不符。"}', requests.Timeout("local timeout")):
            with self.subTest(response=response), patch.object(service, "_call_deepseek") as call:
                if isinstance(response, Exception):
                    call.side_effect = response
                else:
                    call.return_value = response
                result = service.explain_wrong_answer(question, reference, "Math")
                self.assertIn("仅凭最终答案无法确定错在哪一步", result["error_reason"])
                self.assertIn(reference["solution_steps"][0], result["error_reason"])
                self.assertEqual(result["grade_status"], "wrong")
                self.assertEqual(result["standard_answer"], "C")
