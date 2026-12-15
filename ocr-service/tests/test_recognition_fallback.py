import unittest
from unittest.mock import Mock, patch

import numpy as np

from app.service.ocr.recognition_fallback import baidu_region_with_fallback
from app.service.ocr.task.recognition_feedback import photo_outcome

MODULE = "app.service.ocr.recognition_fallback"


class RecognitionFallbackTest(unittest.TestCase):
    def test_baidu_success_does_not_call_qwen(self):
        material = {"content": "(x+1)=0", "options": [], "handwriting_status": "ok"}
        with patch(f"{MODULE}.read_region", return_value=material) as read, patch(f"{MODULE}.qwen_region") as fallback:
            result = baidu_region_with_fallback(None, 8, "Math", True, None, Mock())
        self.assertEqual(result["recognition_source"], "baidu")
        self.assertEqual(read.call_count, 1)
        fallback.assert_not_called()

    def test_two_incomplete_baidu_reads_escalate_to_qwen(self):
        broken = {"content": "f(x-2=0", "options": [], "handwriting_status": "unknown"}
        repaired = {"content": "f(x-2)=0", "options": [], "handwriting_status": "ok", "recognition_source": "qwen"}
        with patch(f"{MODULE}.read_region", return_value=broken) as read, patch(f"{MODULE}.qwen_region", return_value=repaired) as fallback:
            result = baidu_region_with_fallback(None, 8, "Math", True, None, Mock())
        self.assertEqual(result, repaired)
        self.assertEqual(read.call_count, 2)
        fallback.assert_called_once()

    def test_failed_fallback_stays_pending(self):
        with patch(f"{MODULE}.read_region", side_effect=ValueError()), patch(f"{MODULE}.qwen_region", side_effect=ValueError()):
            result = baidu_region_with_fallback(None, 8, "Math", True, None, Mock())
        self.assertTrue(result["review_reason"])
        self.assertEqual(result["handwriting_status"], "unknown")

    def test_third_feedback_distinguishes_low_quality(self):
        self.assertEqual(photo_outcome(np.full((800, 600, 3), 255, dtype=np.uint8)), "retake_photo")
        with patch("app.service.ocr.task.recognition_feedback.PaperProcessor.assess_quality",
                   return_value={"sharpness": .20, "contrast": .30}):
            self.assertEqual(photo_outcome(np.zeros((800, 600, 3), dtype=np.uint8)), "undetermined")


class NativeBaiduPageFallbackTests(unittest.TestCase):
    def test_baidu_business_error_keeps_diagnostic_and_recovers_with_web(self):
        from requests import Response
        from app.core.logger import logger
        from app.service.ocr.ocr_service import OCRService
        from app.service.ocr.runtime_settings import RuntimeSettings
        from app.service.ocr.task.token_usage import TokenUsageCollector

        response = Response()
        response.status_code = 200
        response._content = b'{"error_code":17,"error_msg":"Open api daily request limit reached","log_id":8123}'
        image = np.full((800, 600, 3), 255, dtype=np.uint8)
        # 统一兜底的返回约定：request_json 返回 result 字典，题目放在 questions 里。
        recovered = {"questions": [{"number": "1", "type": 1,
                                    "content": "Calculate the quotient of twelve divided by three.",
                                    "student_answer": "4"}]}
        collector = TokenUsageCollector(1)
        with patch.object(OCRService, "_safe_imread", return_value=(image, None)), \
             patch.object(OCRService, "_make_crop_batch_dir"), \
             patch("app.service.ocr.baidu_ocr.access_token", return_value="local-fixture"), \
             patch("app.service.ocr.baidu_ocr.requests.post", return_value=response) as post, \
             patch("app.service.ocr.baidu_ocr._notify_unavailable"), \
             patch("app.service.ocr.ocr_service.web_recovery_enabled", return_value=True), \
             patch("app.service.ocr.qwen_web.request_json", return_value=recovered) as qwen, \
             patch.object(logger, "warning", wraps=logger.warning) as warnings:
            result = OCRService._recognize_with_aliyun(
                ["page.jpg"], "SHighSchool_English", token_collector=collector,
                runtime_settings=RuntimeSettings(), native_grading=True)
            diagnostic = next(call.args for call in warnings.call_args_list
                              if call.args and str(call.args[0]).startswith("上游调用失败"))
            self.assertEqual(diagnostic[1:], ("百度", "doc_analysis", 200, "17",
                                              "Open api daily request limit reached", "8123"))
            self.assertEqual(result["failed_pages"], [])
            question = result["questions"][0]
            self.assertEqual(question["student_answer"], "4")
        self.assertTrue(post.call_args.args[0].endswith("/doc_analysis"))
        post.assert_called_once()
        # 失败页由统一兜底一次性送千问，阶段标识固定为 combined_fallback。
        self.assertEqual(qwen.call_args.args[2], "combined_fallback")
        self.assertTrue(qwen.call_args.args[0].startswith("data:image/jpeg;base64,"))
        self.assertIn("第1页", qwen.call_args.args[1])
        self.assertIn("ocr_api_rejected", {entry["stage"] for entry in collector.records()})

    def test_failed_native_page_calls_qwen_on_the_original_image(self):
        import numpy as np
        from app.service.ocr.ocr_service import OCRService
        from app.service.ocr.runtime_settings import RuntimeSettings

        image = np.zeros((20, 30, 3), dtype=np.uint8)
        recovered = {"questions": [{"number": "12", "type": 1,
                                    "content": "Original printed question", "student_answer": "B"}]}
        with patch.object(OCRService, "_safe_imread", return_value=(image, None)), \
             patch.object(OCRService, "_make_crop_batch_dir"), \
             patch("app.service.ocr.baidu_grading.recognize_baidu_page", side_effect=RuntimeError), \
             patch("app.service.ocr.ocr_service.web_recovery_enabled", return_value=True), \
             patch("app.service.ocr.qwen_web.request_json", return_value=recovered) as qwen:
            result = OCRService._recognize_with_aliyun(
                ["page.jpg"], "SHighSchool_English", runtime_settings=RuntimeSettings(), native_grading=True)
        # 兜底送的是失败页原图（拼接图经 base64 编码），不再逐页调用 recognize_page。
        self.assertTrue(qwen.call_args.args[0].startswith("data:image/jpeg;base64,"))
        self.assertIn("第1页", qwen.call_args.args[1])
        self.assertEqual(qwen.call_args.args[2], "combined_fallback")
        self.assertEqual(result["failed_pages"], [])
        self.assertEqual(result["questions"][0]["student_answer"], "B")

    def test_aliyun_page_failure_uses_same_qwen_fallback(self):
        from app.service.ocr.ocr_service import OCRService
        from app.service.ocr.runtime_settings import RuntimeSettings

        image = np.zeros((20, 30, 3), dtype=np.uint8)
        recovered = {"questions": [{"number": "12", "type": 1,
                                    "content": "Verified stem", "student_answer": "B"}]}
        with patch.object(OCRService, "_safe_imread", return_value=(image, None)), \
             patch.object(OCRService, "_make_crop_batch_dir"), \
             patch("app.service.ocr.ocr_service.web_recovery_enabled", return_value=True), \
             patch("app.service.ocr.independent_routes.recognize_page",
                   side_effect=RuntimeError("Aliyun failed")) as reader, \
             patch("app.service.ocr.qwen_web.request_json", return_value=recovered) as qwen:
            result = OCRService._recognize_with_aliyun(
                ["page.jpg"], "SHighSchool_English", runtime_settings=RuntimeSettings(paper_provider="aliyun"))
        # 主链路只尝试一次 aliyun，失败后由统一兜底接管。
        self.assertEqual([call.args[0] for call in reader.call_args_list], ["aliyun"])
        self.assertEqual(qwen.call_args.args[2], "combined_fallback")
        self.assertEqual(result["failed_pages"], [])

    def test_empty_answer_card_tries_qwen(self):
        from app.service.ocr.recognition_fallback import read_card_with_fallback

        image, service = object(), object()
        with patch("app.service.ocr.recognition_fallback.web_recovery_enabled", return_value=True), \
             patch("app.service.ocr.independent_routes.recognize_card", side_effect=["", "12. B"]) as reader:
            self.assertEqual(read_card_with_fallback("baidu", image, service, None), "12. B")
        self.assertEqual([call.args[0] for call in reader.call_args_list], ["baidu", "qwen_web"])

    def test_local_ocr_failure_retries_with_qwen(self):
        from app.service.ocr.ocr_service import OCRService
        from app.service.ocr.runtime_settings import RuntimeSettings

        with patch.object(OCRService, "_recognize_local_page_isolated", return_value={"success": False}), \
             patch("app.service.ocr.ocr_service.web_recovery_enabled", return_value=True), \
             patch("app.service.ocr.runtime_settings.load_runtime_settings", return_value=RuntimeSettings()), \
             patch.object(OCRService, "_recognize_with_aliyun",
                          return_value={"success": True, "questions": []}) as reader:
            self.assertTrue(OCRService.recognize(image_paths=["page.jpg"], engine="paddle")["success"])
        self.assertEqual(reader.call_args.kwargs["recovery_only"], True)

    def test_arrearage_skips_subsequent_remote_calls_in_the_same_run(self):
        from requests import Response
        from app.service.ocr.aliyun_vision.vision_api import VisionAccountBlocked, call_vision_api
        from app.service.ocr.task.token_usage import TokenUsageCollector

        response = Response()
        response.status_code = 400
        response._content = b'{"code":"Arrearage"}'
        collector = TokenUsageCollector(1)
        with patch("app.service.ocr.aliyun_vision.vision_api.requests.post", return_value=response) as post, \
             patch("app.service.ocr.aliyun_vision.vision_api.notify_provider_issue"):
            for _ in range(2):
                with self.assertRaises(VisionAccountBlocked):
                    call_vision_api("placeholder", {"model": "test"}, 1, collector)
        post.assert_called_once()

    def test_bailian_arrearage_does_not_disable_web_slice_recovery(self):
        from requests import Response
        from app.core.logger import logger
        from app.service.ocr.aliyun_vision.vision_api import VisionAccountBlocked, call_vision_api
        from app.service.ocr.recognition_fallback import qwen_region
        from app.service.ocr.task.token_usage import TokenUsageCollector

        response = Response()
        response.status_code = 400
        response._content = b'{"code":"Arrearage"}'
        collector = TokenUsageCollector(1)
        service = Mock()
        service._encode_crop_to_base64.return_value = "local-image"
        transcription = {"number": 8, "complete": True, "stem": "计算十二除以三。",
                         "options": [], "answer": "4", "status": "ok"}
        with patch("app.service.ocr.aliyun_vision.vision_api.requests.post", return_value=response) as post, \
             patch("app.service.ocr.aliyun_vision.vision_api.notify_provider_issue") as notify, \
             patch.object(logger, "error", wraps=logger.error) as errors, \
             patch(f"{MODULE}.web_recovery_enabled", return_value=True), \
             patch("app.service.ocr.independent_routes._web_vision", return_value=transcription) as web, \
             patch(f"{MODULE}.request_json", return_value={"verified": True}) as verify:
            with self.assertRaises(VisionAccountBlocked):
                call_vision_api("local-fixture", {"model": "mock"}, 1, collector, stage="vision_region_transcription")
            self.assertTrue(collector.vision_account_blocked)
            recovered = qwen_region(object(), 8, "Math", True, collector, service)

        notify.assert_called_once_with("dashscope_arrearage")
        diagnostic = next(call.args for call in errors.call_args_list if "HTTP 失败" in call.args[0])
        self.assertEqual(diagnostic[-3:], (400, "Arrearage", "百炼账号欠费或被限制"))
        self.assertFalse(any("百度" in str(call.args) for call in errors.call_args_list))
        self.assertEqual((recovered["handwriting_text"], recovered["recognition_source"]), ("4", "qwen"))
        post.assert_called_once()
        web.assert_called_once()
        verify.assert_called_once()
