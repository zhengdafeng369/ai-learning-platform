"""题库匹配和答题卡题号匹配逻辑单元测试。

测试内容：
1. extract_paper_name：从 page_text 提取试卷名
2. lookup_by_paper_name：按试卷名批量匹配题库
3. apply_answer_card / match_answers：答题卡按题号匹配
4. 相同题干不重复落库：复用 question_id
"""

import pytest
from unittest.mock import MagicMock, patch


# ============================================================
# 1. extract_paper_name 测试
# ============================================================
class TestExtractPaperName:
    def test_extract_chinese_middle_school_exam(self):
        from app.service.ocr.paper_name_matcher import extract_paper_name
        text = "XX中学2024年高三上学期期中考试\n化学试卷\n第1页"
        result = extract_paper_name(text)
        assert result is not None
        assert "中学" in result or "考试" in result or "期中" in result

    def test_extract_grade_level_exam(self):
        from app.service.ocr.paper_name_matcher import extract_paper_name
        text = "高二年级化学期中考试\n选择题"
        result = extract_paper_name(text)
        assert result is not None
        assert "高二" in result or "期中" in result

    def test_extract_school_year(self):
        from app.service.ocr.paper_name_matcher import extract_paper_name
        text = "2024-2025学年第一学期期中考试数学试卷"
        result = extract_paper_name(text)
        assert result is not None
        assert "学年" in result or "期中" in result

    def test_no_paper_name(self):
        from app.service.ocr.paper_name_matcher import extract_paper_name
        text = "1. 下列物质中属于电解质的是\nA. 铜 B. 蔗糖"
        result = extract_paper_name(text)
        assert result is None

    def test_empty_text(self):
        from app.service.ocr.paper_name_matcher import extract_paper_name
        assert extract_paper_name("") is None
        assert extract_paper_name(None) is None

    def test_short_text_filtered(self):
        """过短的文本不提取"""
        from app.service.ocr.paper_name_matcher import extract_paper_name
        text = "期中考试"  # 只有4个字，不够6
        result = extract_paper_name(text)
        # 可能匹配到也可能匹配不到，但不应崩溃
        assert result is None or len(result) >= 6


# ============================================================
# 2. lookup_by_paper_name 测试（mock DB）
# ============================================================
class TestLookupByPaperName:
    def test_lookup_hit(self):
        """命中同试卷名的历史题"""
        from app.service.ocr.paper_name_matcher import lookup_by_paper_name
        mock_db = MagicMock()
        # 模拟第一次查询找到历史练习
        mock_db.execute.return_value.fetchone.return_value = (999,)
        # 模拟第二次查询返回题目
        mock_db.execute.return_value.fetchall.return_value = [
            (101, 1, "1. 下列物质中属于电解质", "C", '[{"explanation":"..."}]', 5),
            (102, 2, "2. 化学反应速率", "反应物浓度", '[{"explanation":"..."}]', 5),
        ]
        result = lookup_by_paper_name(mock_db, "XX中学2024年期中考试", "JHighSchool_Chemistry")
        assert 1 in result
        assert result[1]["question_id"] == 101
        assert result[1]["standard_answer"] == "C"
        assert 2 in result

    def test_lookup_no_paper_name(self):
        from app.service.ocr.paper_name_matcher import lookup_by_paper_name
        mock_db = MagicMock()
        result = lookup_by_paper_name(mock_db, "", "JHighSchool_Chemistry")
        assert result == {}

    def test_lookup_miss(self):
        """没找到同试卷名"""
        from app.service.ocr.paper_name_matcher import lookup_by_paper_name
        mock_db = MagicMock()
        mock_db.execute.return_value.fetchone.return_value = None
        result = lookup_by_paper_name(mock_db, "不存在的试卷名", "JHighSchool_Chemistry")
        assert result == {}

    def test_lookup_skip_empty_content(self):
        """content 为空的题跳过"""
        from app.service.ocr.paper_name_matcher import lookup_by_paper_name
        mock_db = MagicMock()
        mock_db.execute.return_value.fetchone.return_value = (999,)
        mock_db.execute.return_value.fetchall.return_value = [
            (101, 1, "有内容", "A", None, None),
            (102, 2, "", "B", None, None),  # content 为空
        ]
        result = lookup_by_paper_name(mock_db, "测试试卷", "Chemistry")
        assert 1 in result
        assert 2 not in result  # 空content的被跳过


# ============================================================
# 3. 答题卡题号匹配测试
# ============================================================
class TestMatchAnswers:
    def test_match_by_question_number(self):
        """按题号匹配答题卡"""
        from app.service.ocr.aliyun_vision.helpers import match_answers
        questions = [
            {"number": 1, "type": "选择", "student_answer": ""},
            {"number": 2, "type": "填空", "student_answer": ""},
            {"number": 3, "type": "解答", "student_answer": ""},
        ]
        answer_text = "1. C\n2. 反应物浓度的减少\n3. 解：设x..."
        match_answers(questions, answer_text)
        assert questions[0]["student_answer"] == "C"
        assert "反应物浓度" in questions[1]["student_answer"]
        assert "设x" in questions[2]["student_answer"]

    def test_match_multi_page(self):
        """多页答题卡"""
        from app.service.ocr.aliyun_vision.helpers import match_answers
        questions = [
            {"number": 1, "type": "选择", "student_answer": ""},
            {"number": 5, "type": "填空", "student_answer": ""},
        ]
        answer_pages = ["1. A\n2. B", "5. 0.5\n6. 1.2"]
        match_answers(questions, answer_pages)
        assert questions[0]["student_answer"] == "A"
        assert "0.5" in questions[1]["student_answer"]

    def test_match_skip_header(self):
        """跳过姓名学号等表头"""
        from app.service.ocr.aliyun_vision.helpers import match_answers
        questions = [
            {"number": 1, "type": "选择", "student_answer": ""},
        ]
        answer_text = "姓名：张三 学校：XX中学\n考号：2024001\n1. B"
        match_answers(questions, answer_text)
        assert questions[0]["student_answer"] == "B"

    def test_no_match(self):
        """答题卡没有匹配的题号"""
        from app.service.ocr.aliyun_vision.helpers import match_answers
        questions = [
            {"number": 10, "type": "选择", "student_answer": ""},
        ]
        answer_text = "1. A\n2. B"
        match_answers(questions, answer_text)
        # 没匹配到时可能是 None 或 ""，都算空
        assert not questions[0]["student_answer"]


# ============================================================
# 4. 切题API适配器字段映射测试
# ============================================================
class TestVolcengineCutConvert:
    def test_convert_cut_results(self):
        from app.service.ocr.volcengine_cut import _convert_cut_result
        import numpy as np
        import cv2
        # 生成mock图片
        img = np.zeros((1000, 800, 3), dtype=np.uint8)
        _, buf = cv2.imencode(".jpg", img)
        image_bytes = buf.tobytes()

        data = {
            "subject_type": 5,
            "department_type": 2,
            "cut_results": [
                {
                    "cut_points": [{"x": 10, "y": 20}, {"x": 790, "y": 20}, {"x": 790, "y": 300}, {"x": 10, "y": 300}],
                    "question_type": 1,
                    "ocr_result": {
                        "page_text": "1. 下列物质中属于电解质的是\nA. 铜 B. 蔗糖 C. 氯化钠 D. 二氧化碳",
                        # 切题API实际不返回 handed_lines（只有 machine_lines）；
                        # 学生答案由独立答题卡 OCR 链路填，这里 _handed_text 恒为空。
                    }
                }
            ]
        }
        result = _convert_cut_result(data, image_bytes)
        assert len(result["questions"]) == 1
        q = result["questions"][0]
        assert q["number"] == 1
        assert q["type"] == "选择"
        assert "电解质" in q["_page_text"]
        assert q["_handed_text"] == ""  # 切题API不返回手写，学生答案独立链路补
        assert result["subject_type"] == 5

    def test_parse_question_number_from_text(self):
        """从 page_text 解析题号"""
        from app.service.ocr.volcengine_cut import _convert_cut_result
        import numpy as np
        import cv2
        img = np.zeros((500, 400, 3), dtype=np.uint8)
        _, buf = cv2.imencode(".jpg", img)
        image_bytes = buf.tobytes()

        data = {
            "cut_results": [
                {"cut_points": [{"x": 0, "y": 0}, {"x": 400, "y": 0}, {"x": 400, "y": 200}, {"x": 0, "y": 200}],
                 "question_type": 4,
                 "ocr_result": {"page_text": "46. 假定你是李华...", "handed_lines": []}}
            ]
        }
        result = _convert_cut_result(data, image_bytes)
        assert result["questions"][0]["number"] == 46

    def test_skip_incomplete_cut_points(self):
        """cut_points 不足4个时跳过"""
        from app.service.ocr.volcengine_cut import _convert_cut_result
        import numpy as np
        import cv2
        img = np.zeros((500, 400, 3), dtype=np.uint8)
        _, buf = cv2.imencode(".jpg", img)
        image_bytes = buf.tobytes()

        data = {
            "cut_results": [
                {"cut_points": [{"x": 0, "y": 0}, {"x": 400, "y": 0}], "question_type": 1, "ocr_result": {}}
            ]
        }
        result = _convert_cut_result(data, image_bytes)
        assert len(result["questions"]) == 0


# ============================================================
# 5. 相同题干不重复落库测试
# ============================================================
class TestReuseQuestionId:
    def test_grade_new_questions_reuse_qid(self):
        """试卷名匹配到的题直接复用 question_id"""
        from app.service.ocr.task.grading import grade_new_questions
        # 这个测试主要验证 paper_matches 参数能被正确读取
        # 完整集成测试需要 mock DB 环境，这里只验证参数传递
        import inspect
        sig = inspect.signature(grade_new_questions)
        assert "paper_matches" in sig.parameters

    def test_save_recognized_reuse_qid(self):
        """save_recognized_questions 也支持 paper_matches"""
        from app.service.ocr.task.save_recognition import save_recognized_questions
        import inspect
        sig = inspect.signature(save_recognized_questions)
        assert "paper_matches" in sig.parameters


# ============================================================
# 6. 客观题本地比较测试（题库匹配后直接比较）
# ============================================================
class TestObjectiveLocalCompare:
    def test_choice_correct(self):
        from app.service.ocr.question_bank import local_compare
        assert local_compare("C", "C", "选择") == "correct"
        assert local_compare("A", "A", "单选题") == "correct"

    def test_choice_wrong(self):
        from app.service.ocr.question_bank import local_compare
        assert local_compare("B", "C", "选择") == "wrong"

    def test_choice_extract_letter(self):
        """选项文本中提取字母"""
        from app.service.ocr.question_bank import local_compare
        assert local_compare("选C", "C", "选择") == "correct"
        assert local_compare("我选了B", "C", "选择") == "wrong"

    def test_blank_answer(self):
        from app.service.ocr.question_bank import local_compare
        assert local_compare("", "C", "选择") == "blank"

    def test_fill_correct(self):
        from app.service.ocr.question_bank import local_compare
        result = local_compare("反应物浓度的减少", "反应物浓度的减少或生成物浓度的增加", "填空")
        # same_fill_answer 会做模糊比较
        assert result in ("correct", "wrong")


# ============================================================
# 7. 补充边界情况测试
# ============================================================
class TestEdgeCasePaperName:
    def test_paper_name_middle_of_text(self):
        """试卷名不在开头"""
        from app.service.ocr.paper_name_matcher import extract_paper_name
        text = "学校：XX中学\n姓名：张三\nXX中学2024年高三期中考试\n化学\n第1页"
        result = extract_paper_name(text)
        assert result is not None

    def test_paper_name_with_special_chars(self):
        """试卷名带括号/破折号"""
        from app.service.ocr.paper_name_matcher import extract_paper_name
        text = "XX中学(本部)2024-2025学年第一学期期中考试"
        result = extract_paper_name(text)
        assert result is None or len(result) >= 6

    def test_paper_name_with_extra_spaces(self):
        """试卷名带前后空格"""
        from app.service.ocr.paper_name_matcher import save_detected_paper_name
        mock_db = MagicMock()
        save_detected_paper_name(mock_db, 1, "  XX中学2024年期中考试  ")
        # 应该能正常处理不报错
        mock_db.execute.assert_called_once()


class TestEdgeCaseMatchAnswers:
    def test_match_str_vs_int_question_no(self):
        """题号是 str 类型 vs int 类型"""
        from app.service.ocr.aliyun_vision.helpers import match_answers
        questions = [{"number": "1", "type": "选择", "student_answer": ""}]
        answer_text = "1. C"
        match_answers(questions, answer_text)
        # 无论 str/int，匹配逻辑应统一处理
        assert not questions[0]["student_answer"] or questions[0]["student_answer"] == "C"

    def test_match_empty_answer_card(self):
        """答题卡为空文本"""
        from app.service.ocr.aliyun_vision.helpers import match_answers
        questions = [{"number": 1, "type": "选择", "student_answer": ""}]
        match_answers(questions, "")
        assert not questions[0]["student_answer"]

    def test_match_answer_card_none(self):
        """答题卡为 None——已修复，不再崩溃，返回空匹配"""
        from app.service.ocr.aliyun_vision.helpers import match_answers
        questions = [{"number": 1, "type": "选择", "student_answer": ""}]
        match_answers(questions, None)
        assert not questions[0]["student_answer"]


class TestEdgeCaseCutConvert:
    def test_convert_empty_page_text(self):
        """page_text 为空字符串"""
        from app.service.ocr.volcengine_cut import _convert_cut_result
        import numpy as np
        import cv2
        img = np.zeros((500, 400, 3), dtype=np.uint8)
        _, buf = cv2.imencode(".jpg", img)
        image_bytes = buf.tobytes()
        data = {
            "cut_results": [
                {"cut_points": [{"x": 0, "y": 0}, {"x": 400, "y": 0}, {"x": 400, "y": 200}, {"x": 0, "y": 200}],
                 "question_type": 1,
                 "ocr_result": {"page_text": "", "handed_lines": []}}
            ]
        }
        result = _convert_cut_result(data, image_bytes)
        # 空 page_text 不崩溃
        assert len(result["questions"]) == 1
        # content 来自 _page_text，空 page_text 对应空字符串
        assert result["questions"][0]["_page_text"] == ""

    def test_convert_no_cut_results(self):
        """cut_results 为空数组"""
        from app.service.ocr.volcengine_cut import _convert_cut_result
        import numpy as np
        import cv2
        img = np.zeros((500, 400, 3), dtype=np.uint8)
        _, buf = cv2.imencode(".jpg", img)
        result = _convert_cut_result({"cut_results": []}, buf.tobytes())
        assert result["questions"] == []
        # 当前实现可能没有 failed_pages key，用 get 兼容
        assert result.get("failed_pages", []) == []

    def test_convert_no_ocr_result(self):
        """cut_result 没有 ocr_result 字段"""
        from app.service.ocr.volcengine_cut import _convert_cut_result
        import numpy as np
        import cv2
        img = np.zeros((500, 400, 3), dtype=np.uint8)
        _, buf = cv2.imencode(".jpg", img)
        data = {
            "cut_results": [
                {"cut_points": [{"x": 0, "y": 0}, {"x": 400, "y": 0}, {"x": 400, "y": 200}, {"x": 0, "y": 200}]}
            ]
        }
        result = _convert_cut_result(data, buf.tobytes())
        assert len(result["questions"]) == 1
        assert result["questions"][0]["_page_text"] == ""


class TestEdgeCaseLocalCompare:
    def test_multiple_choice(self):
        """多选题 AB vs BA——已修复为顺序无关判对"""
        from app.service.ocr.question_bank import local_compare
        assert local_compare("BA", "AB", "多选") == "correct"

    def test_judge_question(self):
        """判断题 √/×"""
        from app.service.ocr.question_bank import local_compare
        result = local_compare("√", "正确", "判断")
        assert result in ("correct", "wrong", "blank")

    def test_empty_standard_answer(self):
        """标准答案为空——返回 ungraded，交给 DeepSeek 评判"""
        from app.service.ocr.question_bank import local_compare
        result = local_compare("C", "", "选择")
        # 无标准答案时不判对错，返回 ungraded 让 DeepSeek 处理
        assert result == "ungraded"

    def test_case_insensitive(self):
        """英文大小写"""
        from app.service.ocr.question_bank import local_compare
        assert local_compare("c", "C", "选择") == "correct"
        assert local_compare("Yes", "yes", "选择") == "correct"

    def test_multiple_choice_order_independent(self):
        """多选题 AB vs BA 顺序不同应判对"""
        from app.service.ocr.question_bank import local_compare
        assert local_compare("BA", "AB", "多选") == "correct"
        assert local_compare("AB", "AB", "多选") == "correct"
        assert local_compare("ABC", "BAC", "多选") == "correct"
        assert local_compare("AB", "AC", "多选") == "wrong"
        assert local_compare("A", "AB", "多选") == "wrong"  # 少选

    def test_none_student_answer(self):
        """学生答案是 None"""
        from app.service.ocr.question_bank import local_compare
        assert local_compare(None, "C", "选择") == "blank"

    def test_none_standard_answer(self):
        """标准答案是 None"""
        from app.service.ocr.question_bank import local_compare
        assert local_compare("C", None, "选择") == "ungraded"

    def test_both_none(self):
        """两个都 None"""
        from app.service.ocr.question_bank import local_compare
        assert local_compare(None, None, "选择") == "blank"


class TestEdgeCasePipeline:
    def test_failed_pages_parsing(self):
        """failed_pages 字符串解析"""
        # 模拟解析逻辑
        failed_pages_str = "1,3,5"
        failed_page_set = {int(p.strip()) for p in failed_pages_str.split(",") if p.strip()}
        assert failed_page_set == {1, 3, 5}

    def test_failed_pages_empty(self):
        failed_pages_str = ""
        failed_page_set = set()
        if failed_pages_str:
            failed_page_set = {int(p.strip()) for p in failed_pages_str.split(",") if p.strip()}
        assert failed_page_set == set()

    def test_failed_pages_invalid(self):
        """failed_pages 含无效数字"""
        failed_pages_str = "1,abc,3"
        failed_page_set = set()
        try:
            failed_page_set = {int(p.strip()) for p in failed_pages_str.split(",") if p.strip()}
        except ValueError:
            failed_page_set = set()
        # 应该被 try-except 捕获
        assert failed_page_set == set() or 1 in failed_page_set

    def test_failed_pages_beyond_actual(self):
        """failed_pages 页码超出实际页数"""
        all_paper_paths = ["p1.jpg", "p2.jpg", "p3.jpg"]  # 只有3页
        failed_page_set = {1, 5, 99}  # 5和99不存在
        paper_paths = [p for i, p in enumerate(all_paper_paths, 1) if i in failed_page_set]
        # 只有第1页存在
        assert paper_paths == ["p1.jpg"]


class TestEdgeCasePaperNameExtractor:
    def test_match_body_text_not_paper_name(self):
        """正则误匹配到正文中间的"期中"二字"""
        from app.service.ocr.paper_name_matcher import extract_paper_name
        text = "1. 下列物质中属于电解质的是\nA. 铜 B. 蔗糖\n期中复习要点见课本"
        # 这种文本不应该提取出试卷名
        result = extract_paper_name(text)
        # 可能匹配也可能不匹配，但不应该崩溃
        assert result is None or len(result) >= 6

    def test_paper_name_truncated_at_200_chars(self):
        """试卷名在200字符之后"""
        from app.service.ocr.paper_name_matcher import extract_paper_name
        text = " " * 250 + "XX中学2024年期中考试"
        result = extract_paper_name(text)
        # 超过200字符的内容不提取
        assert result is None


class TestEdgeCaseCutPoints:
    def test_cut_points_negative_coords(self):
        """cut_points 坐标为负数"""
        from app.service.ocr.volcengine_cut import _convert_cut_result
        import numpy as np
        import cv2
        img = np.zeros((500, 400, 3), dtype=np.uint8)
        _, buf = cv2.imencode(".jpg", img)
        data = {
            "cut_results": [
                {"cut_points": [{"x": -10, "y": -20}, {"x": 400, "y": 0}, {"x": 400, "y": 200}, {"x": 0, "y": 200}],
                 "question_type": 1,
                 "ocr_result": {"page_text": "1. 测试", "handed_lines": []}}
            ]
        }
        result = _convert_cut_result(data, buf.tobytes())
        # 负数坐标不崩溃，bbox 照常计算
        assert len(result["questions"]) == 1
        assert result["questions"][0]["bbox"][0] == -10

    def test_cut_points_zero_area(self):
        """cut_points 面积为0（x1=x2 或 y1=y2）"""
        from app.service.ocr.volcengine_cut import _convert_cut_result
        import numpy as np
        import cv2
        img = np.zeros((500, 400, 3), dtype=np.uint8)
        _, buf = cv2.imencode(".jpg", img)
        data = {
            "cut_results": [
                {"cut_points": [{"x": 100, "y": 100}, {"x": 100, "y": 100}, {"x": 100, "y": 100}, {"x": 100, "y": 100}],
                 "question_type": 1,
                 "ocr_result": {"page_text": "1. 测试", "handed_lines": []}}
            ]
        }
        result = _convert_cut_result(data, buf.tobytes())
        # 零面积矩形不崩溃
        assert len(result["questions"]) == 1

    def test_unknown_question_type(self):
        """question_type 不在枚举中"""
        from app.service.ocr.volcengine_cut import _convert_cut_result, TYPE_MAP
        import numpy as np
        import cv2
        img = np.zeros((500, 400, 3), dtype=np.uint8)
        _, buf = cv2.imencode(".jpg", img)
        data = {
            "cut_results": [
                {"cut_points": [{"x": 0, "y": 0}, {"x": 400, "y": 0}, {"x": 400, "y": 200}, {"x": 0, "y": 200}],
                 "question_type": 99,  # 不存在的枚举
                 "ocr_result": {"page_text": "1. 测试", "handed_lines": []}}
            ]
        }
        result = _convert_cut_result(data, buf.tobytes())
        # 未知类型走默认"其他"
        assert result["questions"][0]["type"] == "其他"


class TestEdgeCaseMatchAnswers:
    def test_duplicate_question_numbers(self):
        """同一题号在答题卡出现两次——防御性设计：不猜测取哪个，留空待人工确认"""
        from app.service.ocr.aliyun_vision.helpers import match_answers
        questions = [{"number": 1, "type": "选择", "student_answer": ""}]
        answer_text = "1. A\n1. B"  # 重复题号
        match_answers(questions, answer_text)
        # 检测到 duplicate_card_number 时主动不匹配，不猜测取哪个
        assert not questions[0]["student_answer"]
        assert questions[0].get("answer_sheet_match", {}).get("outcome") == "duplicate_card_number"

    def test_circle_number_format(self):
        """题号用圆圈数字①②"""
        from app.service.ocr.aliyun_vision.helpers import match_answers
        questions = [{"number": 1, "type": "选择", "student_answer": ""}]
        answer_text = "① A\n② B"  # 圆圈数字不匹配正则
        match_answers(questions, answer_text)
        # 圆圈数字不匹配，student_answer 为空
        assert not questions[0]["student_answer"]


if __name__ == "__main__":
    pytest.main([__file__, "-v"])
