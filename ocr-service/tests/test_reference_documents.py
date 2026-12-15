import io
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from types import SimpleNamespace
from unittest.mock import patch
from zipfile import ZipFile

import fitz

from app.service.ocr.task.grading import grade_new_questions
from app.service.ocr.task.reference_completion import complete_references


class ReferenceDocumentsTests(unittest.TestCase):
    anchors = [
        "Describe how the temperature changed during the observation.",
        "Explain how an independent variable differs from a control.",
        "Identify the evidence that supports the reported conclusion.",
    ]
    original = "Use the measurements to calculate the average speed."
    full = original + "\n(2) Explain what would change if the distance doubled."

    def test_zxxk_archive_requires_configured_readable_bundle(self):
        from xml.sax.saxutils import escape

        url = "https://www.zxxk.com/soft/998877.html"
        paragraphs = [f"{i}. {stem}" for i, stem in enumerate([*self.anchors, self.original], 1)]
        paragraphs += ["参考答案", "4. 答案：10 m/s", "解析：Divide distance by time."]
        xml = '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>'
        xml += "".join(f"<w:p><w:r><w:t>{escape(line)}</w:t></w:r></w:p>" for line in paragraphs)
        xml += "</w:body></w:document>"
        module = "app.service.ocr.task.reference_completion"
        with TemporaryDirectory() as folder:
            archive = Path(folder) / "998877"
            archive.mkdir()
            paper = archive / "paper.docx"
            with ZipFile(paper, "w") as doc:
                doc.writestr("word/document.xml", xml)

            for label, configured, readable in (("unconfigured", False, True),
                                                  ("authorized", True, True), ("corrupt", True, False)):
                with self.subTest(label=label):
                    if not readable:
                        paper.write_bytes(b"not a document")
                    questions = self._questions()
                    with patch.dict("os.environ", {
                        "OCR_PUBLIC_REFERENCE_ENABLED": "true", "OCR_REFERENCE_CATALOG": "",
                        "OCR_ZXXK_AUTHORIZED_ARCHIVE": folder if configured else "",
                    }), patch(f"{module}.discover_papers", return_value=([], [])) as public, \
                            patch(f"{module}.discover_zxxk_papers", return_value=([url], "candidates_found")) as zxxk, \
                            patch(f"{module}._fetch_public", return_value=(None, "http_403")) as fetch:
                        events = complete_references(questions, "JHighSchool_English", "2026年河南省中考英语", {}, 1)
                    public.assert_called_once()
                    zxxk.assert_called_once()
                    self.assertEqual(fetch.call_args.args[0], url)
                    outcomes = [event["result"] for event in events]
                    if configured and readable:
                        # 归档命中后走的是授权归档校验分支，事件名为 authorized_archive_verified。
                        self.assertIn("authorized_archive_verified", outcomes)
                        self.assertEqual(questions[-1]["published_answer"], "10 m/s")
                        self.assertEqual(questions[-1]["reference_solution_steps"], ["Divide distance by time."])
                        self.assertTrue(any(event.get("anchors") == 3 or event.get("anchors") == 4
                                            for event in events))
                    else:
                        self.assertNotIn("published_answer", questions[-1])
                        self.assertIn("member_download_not_connected", outcomes)
                        self.assertEqual("zxxk_archive_unreadable" in outcomes, configured)

    def test_public_attachment_refusal_retains_http_reason(self):
        from app.service.ocr.task.reference_completion import _read_public

        page = "https://www.zxxk.com/soft/998877.html"
        attachment = "https://www.zxxk.com/mock/exam.pdf"
        link = f'<a href="{attachment}">试题原卷</a>'.encode()
        edition = {}
        with patch("app.service.ocr.task.reference_completion._fetch_public",
                   side_effect=[(link, "parsed"), (None, "http_403")]):
            _read_public(page, edition=edition)
        self.assertEqual(edition["failed_attachments"], [(attachment, "http_403")])

    def test_same_title_and_three_anchors_cannot_replace_conflicting_number(self):
        from app.service.ocr.task.reference_completion import _apply

        questions = self._questions()
        question = questions[-1]
        question.update(number="9", content="正整数 x 与 y 的和为 12，请计算满足这些条件时两数乘积的最大值。")
        original_stem = question["content"]
        candidates = {str(index): {"content": stem} for index, stem in enumerate(self.anchors, 1)}
        candidates["9"] = {"content": original_stem.replace("12", "18"), "electronic_original": True,
                           "material_complete": True, "standard_answer": "81", "solution_steps": ["9×9=81"]}
        events = []

        _apply(questions, [3], "local-mock-other-edition.docx", candidates, events, local=False)

        self.assertEqual(events[0]["anchors"], 3)
        self.assertEqual(events[-1]["result"], "stem_mismatch")
        self.assertEqual(question["content"], original_stem)
        self.assertNotIn("published_answer", question)

    def test_verified_edition_fills_missing_option_and_stem_before_grading(self):
        from app.service.ocr.task.reference_completion import _apply

        questions = self._questions()[:3]
        for question, number in zip(questions, ("1", "4", "5")):
            question["number"] = number
        candidates = {question["number"]: {"content": question["content"]} for question in questions}
        steps = ["两个正整数最接近时乘积最大，3×4=12。"]
        complete_options = [{"label": label, "text": value} for label, value in zip("ABCD", ("2", "3", "4", "8"))]
        choice = {"number": "2", "global_id": "q2", "type": "单选题", "content": "计算二的平方并选择正确的结果。",
                  "options": [option for option in complete_options if option["label"] != "C"], "student_answer": "B"}
        written = {"number": "9", "global_id": "q9", "type": "问答题", "content": "",
                   "printed_material_unconfirmed": True, "student_answer": "12，3×4"}
        candidates["2"] = {**choice, "options": complete_options, "standard_answer": "C"}
        candidates["9"] = {"content": "对满足 x+y=7 且 x、y 是正整数的组合，求 xy 的最大值。",
                           "electronic_original": True, "material_complete": True,
                           "standard_answer": "12", "solution_steps": steps}
        questions.extend((choice, written))
        events = []
        _apply(questions, [3, 4], "local-mock-same-edition.docx", candidates, events, local=False)
        self.assertEqual(events[0]["anchors"], 3)

        class ReachedGrading(Exception):
            pass

        def correct_paper(items, subject):
            by_number = {item["number"]: item for item in items}
            self.assertEqual(by_number["2"]["options"], complete_options)
            self.assertEqual(by_number["2"]["published_answer"], "C")
            self.assertEqual(by_number["2"]["student_answer"], "B")
            self.assertEqual(by_number["9"]["content"], candidates["9"]["content"])
            self.assertEqual(by_number["9"]["published_answer"], "12")
            self.assertEqual(by_number["9"]["reference_solution_steps"], steps)
            self.assertEqual(by_number["9"]["student_answer"], "12，3×4")
            raise ReachedGrading

        with self.assertRaises(ReachedGrading):
            grade_new_questions(None, SimpleNamespace(id=1), SimpleNamespace(correct_paper=correct_paper),
                                questions, "JHighSchool_Math", "Math")

    def _questions(self):
        return [
            {"number": str(number), "type": "问答题", "content": content, "global_id": str(number),
             "student_answer": "my original submission"}
            for number, content in enumerate([*self.anchors, self.original], 1)
        ]

    def _test_document(self, filename, body):
        def fetch(url, _limit):
            if url.endswith(filename):
                return body, "parsed"
            if url == "https://zy.21cnjy.com/777":
                return f'<a href="https://publisher.example/{filename}">原版试卷</a>'.encode(), "parsed"
            return None, "http_404"

        questions = self._questions()
        matches = {3: SimpleNamespace(id=123, answer="stale", solution_steps='["stale"]')}
        with patch.dict("os.environ", {"OCR_PUBLIC_REFERENCE_ENABLED": "true", "OCR_REFERENCE_CATALOG": "",
                                       "OCR_REFERENCE_DOCUMENT_HOSTS": "publisher.example",
                                       "OCR_REFERENCE_PAGE_CACHE_DIR": ""}), \
             patch("app.service.ocr.task.reference_completion.discover_papers",
                   return_value=(["https://zy.21cnjy.com/777"], [])), \
             patch("app.service.ocr.task.reference_completion.discover_zxxk_papers", return_value=([], "no_candidates")), \
             patch("app.service.ocr.task.reference_completion._fetch_public", side_effect=fetch):
            events = complete_references(questions, "JHighSchool_English", "2026年河南省中考英语", matches, 1)
        self.assertIn("Explain what would change", questions[3]["content"])
        self.assertNotIn(3, matches)
        self.assertIn("electronic_original", [event["result"] for event in events])
        return questions

    def test_public_pdf_extends_silent_ocr_truncation(self):
        with fitz.open() as pdf:
            page = pdf.new_page()
            lines = [f"{i}. {value}" for i, value in enumerate([*self.anchors, self.full], 1)]
            page.insert_text((50, 50), "\n".join(lines))
            questions = self._test_document("exam.pdf", pdf.tobytes())
        self.assertEqual(questions[3]["student_answer"], "my original submission")

    def test_public_docx_key_and_steps_reach_grading_before_persistence(self):
        from xml.sax.saxutils import escape

        paragraphs = [f"{i}. {value}" for i, value in enumerate([*self.anchors, self.full], 1)]
        paragraphs += ["参考答案", "4. 答案：10 m/s", "解析：Divide distance by time."]
        parts = [f"<w:p><w:r><w:t>{escape(value)}</w:t></w:r></w:p>" for value in paragraphs]
        xml = ('<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
               '<w:body>' + "".join(parts) + '</w:body></w:document>')
        body = io.BytesIO()
        with ZipFile(body, "w") as doc:
            doc.writestr("word/document.xml", xml)
        questions = self._test_document("exam.docx", body.getvalue())

        class ReachedGrading(Exception):
            pass

        def correct_paper(items, _subject):
            item = next(item for item in items if item["number"] == "4")
            self.assertIn("Explain what would change", item["content"])
            self.assertEqual(item["student_answer"], "my original submission")
            self.assertEqual(item["published_answer"], "10 m/s")
            self.assertEqual(item["reference_solution_steps"], ["Divide distance by time."])
            raise ReachedGrading

        service = SimpleNamespace(correct_paper=correct_paper)
        with self.assertRaises(ReachedGrading):
            grade_new_questions(None, SimpleNamespace(id=1), service, questions, "JHighSchool_English", "English", {})

    def test_same_numbers_in_wrong_edition_are_rejected(self):
        from app.service.ocr.task.reference_completion import _apply, _parse_questions

        questions = self._questions()
        alternate = "\n".join(f"{number}. A substantially different question in another edition."
                              for number in range(1, 5))
        candidates = _parse_questions(alternate, electronic=True)
        candidates["4"]["standard_answer"] = "wrong edition key"
        questions[3]["printed_material_unconfirmed"] = True
        events = []
        _apply(questions, range(len(questions)), "https://publisher.example/other.pdf",
               candidates, events, local=False)
        self.assertEqual(events[0]["result"], "paper_not_verified")
        self.assertEqual(questions[3]["content"], self.original)
        self.assertNotIn("published_answer", questions[3])
