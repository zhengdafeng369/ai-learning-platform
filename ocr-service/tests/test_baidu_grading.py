from io import BytesIO
import unittest
from unittest.mock import Mock, patch

from PIL import Image

from app.service.ocr.baidu_grading import _overlaps, _request, _verdict, correct_page
from app.service.ocr.baidu_ocr import prepare_image


class BaiduGradingTests(unittest.TestCase):
    def test_image_size_is_checked_for_the_requested_endpoint(self):
        output = BytesIO()
        Image.new("RGB", (32, 32)).save(output, "PNG")
        self.assertTrue(prepare_image(output.getvalue(), "doc_analysis").startswith("iVBOR"))
        with self.assertRaisesRegex(ValueError, "512px"):
            prepare_image(output.getvalue(), "correct_edu")

    def test_refreshes_expired_token_and_sends_raw_base64_in_json(self):
        expired = Mock(status_code=200)
        expired.json.return_value = {"error_code": "110"}
        submitted = Mock(status_code=200, ok=True)
        submitted.json.return_value = {"result": {"task_id": "example"}}
        module = "app.service.ocr.baidu_grading"
        with patch(f"{module}.access_token", side_effect=["old", "new"]), \
             patch(f"{module}.invalidate_access_token") as invalidate, \
             patch(f"{module}.time.sleep"), \
             patch(f"{module}.requests.post", side_effect=[expired, submitted]) as post:
            self.assertEqual(_request("create_task", {"image": "+/8="}, None), {"task_id": "example"})
        invalidate.assert_called_once_with("old")
        self.assertEqual(post.call_args.kwargs["params"], {"access_token": "new"})
        self.assertEqual(post.call_args.kwargs["json"], {"image": "+/8="})

    def test_poll_accepts_running_code_without_result(self):
        response = Mock(status_code=200, ok=True)
        response.json.return_value = {"error_code": "60"}
        module = "app.service.ocr.baidu_grading"
        with patch(f"{module}.access_token", return_value="token"), \
             patch(f"{module}.time.sleep"), patch(f"{module}.requests.post", return_value=response):
            self.assertEqual(_request("get_result", {"task_id": "example"}, None), {"status": "Running"})

    def test_submits_then_polls_same_task(self):
        result = {"result": []}
        with patch("app.service.ocr.baidu_grading.prepare_image", return_value="encoded"), patch(
            "app.service.ocr.baidu_grading.time.sleep"), patch(
            "app.service.ocr.baidu_grading._request",
            side_effect=[{"task_id": "example"}, {"status": "Running"},
                         {"status": "Success", "isAllFinished": True, "imageResults": [result]}],
        ) as request:
            self.assertEqual(correct_page(b"photo", None), result)
        self.assertEqual([call.args[0] for call in request.call_args_list],
                         ["create_task", "get_result", "get_result"])
        self.assertEqual(request.call_args.args[1], {"task_id": "example"})

    def test_keep_lenient_and_partial_verdicts_pending(self):
        verdict = {"isFinish": True, "correctResult": 1, "slot": [{"reason": "无法确定，按从宽规则判定正确"}]}
        self.assertEqual(_verdict(verdict, {"type": "选择题"})["grade_status"], "ungraded")
        self.assertEqual(_verdict({"isFinish": True, "correctResult": 2},
                                  {"type": "解答题"})["grade_status"], "ungraded")

    def test_verified_choice_extracts_observed_label(self):
        q = {"type": "选择题", "options": [{"label": "A", "text": "1"}, {"label": "B", "text": "2"}]}
        row = {"isFinish": True, "correctResult": 1, "slot": [{"reason": "作答为选项B，与正确答案一致"}]}
        self.assertEqual(_verdict(row, q)["standard_answer"], "B")
        self.assertEqual(q["handwriting_text"], "B")

    def test_overlap_rejects_an_adjacent_column(self):
        self.assertFalse(_overlaps((0, 30, 160, 100), (170, 30, 330, 100)))
        self.assertTrue(_overlaps((0, 30, 160, 100), (4, 32, 158, 98)))

    def test_recovers_separate_grading_rectangle_from_a_merged_cut(self):
        from app.service.ocr.baidu_grading import _recover_grade_regions

        def line(value, y, x=120, kind="print"):
            return {"words": value, "type": kind,
                    "location": {"left": x, "top": y, "width": 20, "height": 5}}

        words = [
            line("6.相邻栏", 68, x=30),
            line("9.已知条件，则BC", 65, kind="handwriting"),
            line("A. 1", 73), line("C. 3", 88), line("D. 4", 95),
            line("10.下一题", 105),
        ]
        option = line("B. 2", 80)
        cut = {"qus_result": [{"qus_element": [{"elem_type": "3", "elem_word": [
            {"word": option["words"], "word_location": option["location"]},
        ]}]}]}
        row = {"type": 2, "isFinish": True, "correctResult": 1,
               "slot": [{"reason": "作答为选择B、C选项，与正确答案一致"}]}
        bounds = (110, 60, 200, 102)
        args = ([], words, cut, 200, 150, [(9, 3, "多项选择", 6)], 0)
        (_, q), = _recover_grade_regions([(bounds, row)], *args)
        self.assertEqual((q["number"], q["type"], q["handwriting_text"]), ("9", "多选题", "BC"))
        self.assertEqual(q["provider_grade"]["grade_status"], "correct")
        self.assertEqual(q["anchor_source"], "baidu:correct_edu")
        self.assertEqual(q["options"][1], {"label": "B", "text": "2"})
        self.assertEqual(list(_recover_grade_regions([(bounds, row), (bounds, row)], *args)), [])
        self.assertEqual(list(_recover_grade_regions([((110, 60, 200, 120), row)], *args)), [])

    def test_conflict_stays_pending_until_independently_verified(self):
        from app.service.ocr.baidu_grading import reconcile_previous_verdict

        result = {"grade_status": "wrong", "grading_source": "baidu_api"}
        conflict = reconcile_previous_verdict(result, "correct", "", "ABD", "ABD")
        self.assertEqual(conflict["grade_status"], "ungraded")
        rerun = reconcile_previous_verdict(result, "ungraded", conflict["error_reason"], "ABD", "ABD")
        self.assertEqual(rerun["grade_status"], "ungraded")
        exact = {"grade_status": "correct", "grading_source": "exact_math"}
        self.assertEqual(reconcile_previous_verdict(exact, "wrong", "", "ABD", "ABD"), exact)

    def test_parabola_verification_uses_option_contents(self):
        from app.service.ocr.exact_math import parabola_equilateral_choices

        stem = ("已知抛物线 E:y^2=8x,斜率为k(k>0)的直线l经过点(-1,0),"
                "等边三角形ABC的顶点A在E上,顶点B,C均在l上.下列结论正确的有")
        options = [{"label": label, "text": content} for label, content in zip("BCDA", [
            "E的准线方程为x=-2", "若l与E没有公共点,则k>√2",
            "若l与E的唯一公共点为B,则E的焦点在直线AB上", "若k=2,则△ABC面积的最小值为√3/15",
        ])]
        result = parabola_equilateral_choices(stem, options)
        self.assertEqual(result["standard_answer"], "ABC")
        self.assertEqual(len(result["solution_steps"]), 5)

        from app.service.ocr.baidu_grading import verified_provider_grade

        question = {"type": "多选题", "content": stem, "options": options, "handwriting_text": "ABC"}
        vendor_wrong = {"type": 2, "correctResult": 2, "isFinish": True,
                        "slot": [{"reason": "用户作答为ABC，判错"}]}
        adjudicated = verified_provider_grade(vendor_wrong, question)
        self.assertEqual((adjudicated["grade_status"], adjudicated["standard_answer"]), ("correct", "ABC"))
        self.assertEqual((adjudicated["provider_outcome"], adjudicated["grading_source"]), (2, "exact_math"))

    def test_vlm_uses_printed_number_and_xywh_coordinates(self):
        from app.service.ocr.baidu_grading import _vlm_questions

        word = {"words": "17.(15分)证明题", "location": {"left": 120, "top": 30, "width": 20, "height": 10}}
        block = {"qus_id": 1, "location": {"qus_location": [100, 15, 95, 170]},
                 "qus_elements": {"qus_words": "17.(15分)证明题"}}
        question, = _vlm_questions([block], [word], [], 200, 200, [], 0, True)
        self.assertEqual(question["number"], "17")
        self.assertEqual(question["page_region"], (100, 15, 195, 185))
        self.assertEqual(question["provider_grade"]["grade_status"], "ungraded")
        self.assertEqual(list(_vlm_questions([block, block], [word], [], 200, 200, [], 0, True)), [])

    def test_async_cut_keeps_coordinate_frame(self):
        from app.service.ocr.baidu_grading import _multimodal_cut

        with patch("app.service.ocr.baidu_grading.prepare_image", return_value="encoded"), patch(
            "app.service.ocr.baidu_grading.time.sleep"), patch(
                "app.service.ocr.baidu_grading._request", side_effect=[
                    {"task_id": "lookup"}, {"status": "Success", "qus_result": [{"qus_id": 1}]},
                ]) as request:
            self.assertEqual(_multimodal_cut(b"photo", None), [{"qus_id": 1}])
        self.assertIs(request.call_args_list[0].args[1]["direction"], False)
        self.assertIs(request.call_args_list[0].args[1]["enhance"], False)

    def test_uses_cut_direction_when_doc_analysis_omits_it(self):
        from unittest.mock import Mock
        import numpy as np
        from app.service.ocr.baidu_grading import recognize_baidu_page

        service = Mock()
        service._encode_crop_to_png_bytes.side_effect = lambda img: img.shape[:2]
        sideways = np.zeros((60, 100, 3), dtype=np.uint8)
        with patch("app.service.ocr.baidu_grading.analyze", return_value={}) as read, patch(
            "app.service.ocr.baidu_grading.request_ocr", side_effect=[{"direction": 1}, {
                "direction": 0, "qus_result": [],
            }],
        ) as cut:
            with self.assertRaisesRegex(ValueError, "未返回任何区域"):
                recognize_baidu_page(sideways, False, None, service, Mock(), 0)
        self.assertEqual([c.args[0] for c in read.call_args_list], [(60, 100), (100, 60)])
        self.assertEqual([c.args[1] for c in cut.call_args_list], [(60, 100), (100, 60)])

    def test_uses_documented_page_direction_before_cutting(self):
        import numpy as np
        from app.service.ocr.baidu_grading import recognize_baidu_page

        service = Mock()
        service._encode_crop_to_png_bytes.side_effect = lambda image: image.shape[:2]
        sideways = np.zeros((60, 100, 3), dtype=np.uint8)
        with patch("app.service.ocr.baidu_grading.analyze",
                   side_effect=[{"img_direction": 1}, {}]), patch(
            "app.service.ocr.baidu_grading.request_ocr", return_value={"direction": 0, "qus_result": []},
        ) as cut:
            with self.assertRaisesRegex(ValueError, "未返回任何区域"):
                recognize_baidu_page(sideways, False, None, service, Mock(), 0)
        self.assertEqual(cut.call_args.args[1], (100, 60))
        self.assertEqual(cut.call_count, 1)

    def test_fill_verification_preserves_decimal_points(self):
        from app.service.ocr.exact_math import verify_numeric_fill

        stem = r"记 $S_{n}$ 为等差数列 $\{a_{n}\}$ 的前 n 项和. 若 $a_{1}=-1$，$a_{4}=5$，则 $S_{6}=$."
        self.assertEqual(verify_numeric_fill(stem, "24")["standard_answer"], "24")
        self.assertIsNone(verify_numeric_fill(stem.replace("=-1", "=0.1"), "36"))

    def test_vlm_cross_column_footer_does_not_expand_the_question(self):
        from app.service.ocr.baidu_grading import _vlm_regions

        block = {
            "location": {"qus_location": [10, 10, 980, 980]},
            "qus_elements": {"subQs": [
                {"subTitle": "16.（15分）左栏", "subQs_location": [40, 20, 350, 80]},
                {"subTitle": "17.（15分）右栏", "subQs_location": [520, 20, 350, 80]},
                {"subTitle": "(1)证明", "subQs_location": [540, 120, 300, 40],
                 "ans": [{"ans_location": [540, 170, 370, 130], "ans_words": "本题作答"}]},
                {"subTitle": "(2)求周长", "subQs_location": [540, 320, 280, 40],
                 "ans": [{"ans_location": [10, 870, 980, 100], "ans_words": "页底跨栏"}]},
            ]},
        }
        _, (bounds, _, _, answers, _) = list(_vlm_regions(block, 1000, 1000))
        self.assertEqual(bounds, (520, 20, 910, 360))
        self.assertEqual([entry["ans_words"] for entry in answers], ["本题作答"])

    def test_sphere_fill_uses_chord_geometry_instead_of_provider_verdict(self):
        from app.service.ocr.exact_math import verify_numeric_fill

        stem = (r"已知球 O 的体积为 $4\sqrt{3}\pi$，A, B, C, D 四点均在球 O 的球面上，"
                r"$\triangle ABC$ 为等边三角形，$ DA = DB = DC = \sqrt{2} $，则 $\triangle ABC$ 的面积为.")
        self.assertEqual(verify_numeric_fill(stem, r"$\frac{5\sqrt{3}}{4}$")["standard_answer"], "5√3/4")
        self.assertIsNone(verify_numeric_fill(stem, "3√3/4"))
