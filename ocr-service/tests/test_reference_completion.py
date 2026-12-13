import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from app.service.ocr.task.reference_completion import _apply, _public_questions, complete_references


class ReferenceCompletionTests(unittest.TestCase):
    def setUp(self):
        self.questions = [
            {"number": str(n), "type": "单选题", "content": f"第{n}题有一道具有足够长度和辨识度的试卷正文用于核验来源",
             "options": [{"label": "A", "text": "甲"}, {"label": "B", "text": "乙"}], "student_answer": "B"}
            for n in range(1, 4)
        ]
        self.reference = {q["number"]: {"content": q["content"], "options": list(q["options"])}
                          for q in self.questions}

    def test_public_choice_uses_option_content_and_multiple_anchors(self):
        self.reference["2"].update(standard_answer="A",
                                   options=[{"label": "A", "text": "乙"}, {"label": "B", "text": "甲"}])
        events = []
        _apply(self.questions, [1], "public", self.reference, events, local=False)
        self.assertEqual(self.questions[1]["published_answer"], "B")
        self.assertEqual(self.questions[1]["student_answer"], "B")
        self.assertEqual(events[-1]["fields"], ["standard_answer"])

    def test_public_does_not_use_unverified_paper(self):
        self.reference["2"]["standard_answer"] = "A"
        events = []
        _apply(self.questions[:2], [1], "public", self.reference, events, local=False)
        self.assertNotIn("published_answer", self.questions[1])
        self.assertEqual(events[-1]["result"], "paper_not_verified")

    def test_local_catalog_takes_priority_and_preserves_student_evidence(self):
        for item in self.reference.values():
            item["standard_answer"] = "A"
            item["solution_steps"] = ["根据题干条件作答"]
        number = "4"
        stem = "(1)计算以下表达式并写出全部运算步骤注意先计算指数再计算括号"
        self.questions.append({"number": number, "type": "问答题", "content": stem, "student_answer": "42"})
        self.reference[number] = {"content": stem + "\n(2)求解不等式", "standard_answer": "参考",
                                  "figure_description": "数轴", "scoring_reference": "两问各五分",
                                  "solution_steps": ["先计算表达式，再求解不等式"]}
        with tempfile.TemporaryDirectory() as folder:
            catalog = Path(folder) / "papers.json"
            catalog.write_text(json.dumps([{"id": "example", "subject": "Math", "questions": self.reference}]))
            with patch.dict("os.environ", {"OCR_REFERENCE_CATALOG": str(catalog), "OCR_PUBLIC_REFERENCE_ENABLED": "true"}), \
                 patch("app.service.ocr.task.reference_completion._read_public") as read_public:
                events = complete_references(self.questions, "Math", "", {}, 1)
        read_public.assert_not_called()
        self.assertEqual(self.questions[-1]["student_answer"], "42")
        self.assertIn("仍需确认学生续答", self.questions[-1]["review_reason"])
        self.assertIn("scoring_reference", self.questions[-1])
        self.assertTrue(any(event["result"] == "filled" for event in events))

    def test_worker_subject_code_selects_verified_public_source(self):
        from app.service.ocr.task.reference_completion import PUBLIC_PAPERS
        with patch.dict("os.environ", {"OCR_REFERENCE_CATALOG": "", "OCR_PUBLIC_REFERENCE_ENABLED": "true",
                                       "OCR_REFERENCE_SEARCH_KEY": ""}), \
             patch("app.service.ocr.task.reference_completion._read_public",
                   return_value=(self.reference, "parsed")) as read_public:
            complete_references(self.questions, "JHighSchool_Math", "", {}, 1)
        read_public.assert_called_once_with(PUBLIC_PAPERS["Math"][0])

    def test_missing_items_restored_but_existing_unreadable_item_preserved(self):
        for number in ("4", "5"):
            self.reference[number] = {"content": "请计算 2+3", "type": "填空题", "score": "3",
                                      "standard_answer": "5", "solution_steps": ["2+3=5"],
                                      "knowledge_points": [{"name": "整数加法"}]}
        unreadable = {"number": "5", "handwriting_status": "unreadable", "review_reason": "有笔迹但无法转录"}
        self.questions.append(unreadable)
        events = []
        _apply(self.questions, [], "local", self.reference, events, local=True, recover_missing=True)
        restored = self.questions[-1]
        self.assertEqual(restored["number"], "4")
        self.assertEqual(restored["published_answer"], "5")
        self.assertEqual(restored["reference_solution_steps"], ["2+3=5"])
        self.assertNotIn("student_answer", restored)
        self.assertTrue(restored["restored_from_reference"])
        self.assertEqual(unreadable["review_reason"], "有笔迹但无法转录")
        self.assertEqual(events[-1]["result"], "missing_question_restored")

    def test_restored_blank_preserves_reference_and_uses_prior_correct_evidence(self):
        from app.service.ocr.scoring import awarded_score
        from app.service.ocr.task.grading import restored_blank_details
        question = {"published_answer": "5", "reference_solution_steps": ["2+3=5"],
                    "reference_knowledge_points": [{"name": "整数加法"}]}
        result = restored_blank_details({"grade_status": "ungraded"}, question, {"整数加法"})
        self.assertEqual(result["grade_status"], "blank")
        self.assertEqual(awarded_score(3, result["grade_status"]), 0)
        self.assertEqual(result["standard_answer"], "5")
        self.assertEqual(result["solution_steps"], ["2+3=5"])
        self.assertEqual(result["knowledge_points"][0]["mastery_level"], "未掌握")
        self.assertIn("时间安排", result["feedback"])
        self.assertNotIn("时间安排", restored_blank_details({}, question, set())["feedback"])

    def test_verified_formula_continuation_preserves_student_work_and_pending_grade(self):
        from types import SimpleNamespace
        from app.service.ocr.task import reference_completion as module
        supplemental = json.loads((Path(module.__file__).with_name("reference_data") /
                                   "henan-2026-math.json").read_text(encoding="utf-8"))
        candidate = supplemental["questions"]["16"]
        self.reference["16"] = {**candidate, "verified_transcription": True}
        question = {"number": "16", "type": "问答题",
                    "content": r"(10分)16. (10分)(1)计算：$(3-\pi)^{0} - 2^{-1} + \sqrt{\frac{1}{4}}$.",
                    "student_answer": "1"}
        self.questions.append(question)
        before = {**question, "content": question["content"].replace("^{-1}", "^{-2}")}
        events = []
        _apply([*self.questions[:3], before], [3], "public", self.reference, events, local=False)
        self.assertEqual(events[-1]["result"], "stem_mismatch")
        wrong_number = {**question, "content": question["content"].replace("16.", "17.")}
        _apply([*self.questions[:3], wrong_number], [3], "public", self.reference, events, local=False)
        self.assertEqual(events[-1]["result"], "stem_mismatch")
        partial_key = SimpleNamespace(answer="1", solution_steps=["只包含第一问"])
        _apply(self.questions, [3], "public", self.reference, events, local=False, matches={3: partial_key})
        self.assertIn("3x−1≤2", question["content"])
        self.assertIn("（1）1", question["published_answer"])
        self.assertEqual(question["reference_solution_steps"], candidate["solution_steps"])
        self.assertEqual(question["student_answer"], "1")
        self.assertIn("仍需确认学生续答", question["review_reason"])

    def test_preview_without_public_text_cannot_supply_a_key(self):
        self.assertEqual(_public_questions("<body>剩余57%未预览</body>"), {})

    def test_non_math_page_extracts_written_answer_and_explanation(self):
        questions = _public_questions('<p class="assets-intro">英语试题<br/>16. Explain why the writer left.'
                                      '<br/>〖答案〗To catch the train.<br/>〖解析〗Read the final paragraph.</p>')
        self.assertEqual(questions["16"]["standard_answer"], "To catch the train.")
        self.assertEqual(questions["16"]["solution_steps"], ["Read the final paragraph."])

    def test_existing_answer_does_not_prevent_search_for_missing_steps(self):
        from types import SimpleNamespace
        sources = {idx: SimpleNamespace(id=idx, answer="B", solution_steps="[]") for idx in range(3)}
        self.reference["2"].update(standard_answer="B", solution_steps=["从原文找出依据"])
        with patch.dict("os.environ", {"OCR_REFERENCE_CATALOG": "", "OCR_PUBLIC_REFERENCE_ENABLED": "true"}), \
             patch("app.service.ocr.task.reference_completion.discover_papers",
                   return_value=(["https://zy.21cnjy.com/123"], [])) as search, \
             patch("app.service.ocr.task.reference_completion.discover_zxxk_papers", return_value=([], "no_candidates")), \
             patch("app.service.ocr.task.reference_completion._read_public",
                   return_value=(self.reference, "parsed")):
            complete_references(self.questions, "JHighSchool_English", "测试卷2", sources, 1,
                                read_heading=lambda: "河南省实验中学2026-2027学年高三年级10月测评")
        search.assert_called_once_with("河南省实验中学2026-2027学年高三年级10月测评", "英语", "河南")
        self.assertEqual(self.questions[1]["reference_solution_steps"], ["从原文找出依据"])
        self.assertNotIn("published_answer", self.questions[1])

    def test_verified_printed_repair_keeps_unreadable_handwriting_evidence(self):
        candidate = self.reference["2"]
        candidate.update(material_complete=True, verified_transcription=True, standard_answer="B",
                         figure_description="图示材料", solution_steps=["核对原卷图示"])
        question = self.questions[1]
        question["review_reason"] = "区域内图表材料未能完整转写，待复核"
        question["handwriting_status"] = "unreadable"
        _apply(self.questions, [1], "public", self.reference, [], local=False)
        self.assertEqual(question["reference_solution_steps"], ["核对原卷图示"])
        self.assertIsNone(question["review_reason"])
        self.assertTrue(question["ocr_diagnostic"])
        from app.service.ocr.task.grading import no_confirmed_response
        self.assertTrue(no_confirmed_response(question))
        question["handwriting_status"] = "present"
        _apply(self.questions, [1], "public", self.reference, [], local=False)
        self.assertIsNone(question["review_reason"])
        self.assertEqual(question["student_answer"], "B")

    def test_verified_builtin_fills_missing_key_despite_no_public_web(self):
        from types import SimpleNamespace

        question = {"number": "21", "type": "问答题", "content": "混入作答的残缺题干"}
        paper = {
            "paper_url": "https://zy.21cnjy.com/123",
            "paper_fingerprints": ["verified-fingerprint"],
            "questions": {"21": {
                "content": "原卷完整题干与表格",
                "material_complete": True,
                "standard_answer": "4.3 m",
                "solution_steps": ["依据表中数据计算"],
            }},
        }
        match = SimpleNamespace(id=1, answer="", solution_steps='["题库旧解析"]')
        with patch.dict("os.environ", {"OCR_REFERENCE_CATALOG": "", "OCR_PUBLIC_REFERENCE_ENABLED": "false"}), \
             patch("app.service.ocr.task.reference_completion.BUILTIN_REFERENCE", paper):
            complete_references([question], "Math", "", {0: match}, 1, paper_hash="verified-fingerprint")
        self.assertEqual(question["content"], "原卷完整题干与表格")
        self.assertEqual(question["published_answer"], "4.3 m")
        self.assertEqual(question["reference_solution_steps"], ["依据表中数据计算"])

    def test_incomplete_paper_is_distinct_from_blank_work(self):
        from app.service.ocr.task.grading import paper_recognition_incomplete

        failed = [{"content": "", "student_answer": ""}] * 32 + [
            {"content": "完整题干", "student_answer": ""}] * 5
        self.assertTrue(paper_recognition_incomplete(failed))
        self.assertFalse(paper_recognition_incomplete([{"content": "完整题干", "student_answer": ""}] * 37))
        self.assertFalse(paper_recognition_incomplete([*failed, {"content": "题干", "student_answer": "B"}]))

    def test_heading_region_precedes_upload_network_hint(self):
        from app.service.ocr.task.paper_discovery import local_region, paper_title

        heading = paper_title("河南省实验中学 2026—2027 学年高三年级 10 月测评 英语 考试时间：120分钟")
        self.assertEqual(heading, "河南省实验中学2026—2027学年高三年级10月测评")
        with patch.dict("os.environ", {"OCR_REFERENCE_IP_REGIONS": '{"192.0.2.0/24":"江苏"}'}):
            self.assertEqual(local_region(heading, "192.0.2.7"), "河南")
            self.assertEqual(local_region("", "::ffff:192.0.2.7"), "江苏")
            self.assertEqual(local_region("", "192.168.1.7"), "")

    def test_zxxk_is_only_consulted_after_public_sources_leave_missing_fields(self):
        public = "https://zy.21cnjy.com/123"
        paid = "https://www.zxxk.com/soft/456.html"
        for material in self.reference.values():
            material.update(standard_answer="B", solution_steps=["按原题核对"])
        for complete in (True, False):
            with self.subTest(public_complete=complete):
                questions = [dict(question) for question in self.questions]
                calls = []

                def read(url, **kwargs):
                    calls.append(url)
                    if url == public and complete:
                        return self.reference, "electronic_original"
                    return {}, "no_public_exam_text"

                def discover(*_):
                    calls.append("zxxk_search")
                    return [paid], "searched"

                with patch.dict("os.environ", {"OCR_PUBLIC_REFERENCE_ENABLED": "true", "OCR_REFERENCE_CATALOG": ""}), \
                     patch("app.service.ocr.task.reference_completion.discover_papers", return_value=([paid, public], [])), \
                     patch("app.service.ocr.task.reference_completion.discover_zxxk_papers", side_effect=discover), \
                     patch("app.service.ocr.task.reference_completion._read_public", side_effect=read):
                    complete_references(questions, "JHighSchool_English", "2026年河南省中考", {}, 1)
                self.assertEqual(calls, [public] if complete else [public, "zxxk_search", paid])
