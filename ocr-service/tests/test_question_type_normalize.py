"""题型规范化单元测试。

验证 normalize_question_type() 兼容数字/短形式/全形式输入，
且未知题型不默认转解答题。
"""
import pytest
from app.service.ocr.choice_answers import CHOICE_TYPES, normalize_question_type


class TestNormalizeQuestionType:
    """测试 normalize_question_type 的各种输入。"""

    # ===== 火山API短形式（字符串输入） =====

    def test_volcengine_short_choice(self):
        """火山API返回短形式 '选择' → 全形式 '选择题'"""
        assert normalize_question_type("选择") == "选择题"

    def test_volcengine_short_fill(self):
        """火山API返回短形式 '填空' → 全形式 '填空题'"""
        assert normalize_question_type("填空") == "填空题"

    def test_volcengine_short_judge(self):
        """火山API返回短形式 '判断' → 全形式 '判断题'"""
        assert normalize_question_type("判断") == "判断题"

    def test_volcengine_short_solution(self):
        """火山API返回短形式 '解答' → 全形式 '解答题'"""
        assert normalize_question_type("解答") == "解答题"

    def test_volcengine_short_calc(self):
        """火山API返回短形式 '计算' → 全形式 '计算题'"""
        assert normalize_question_type("计算") == "计算题"

    # ===== 百度OCR全形式（字符串输入） =====

    def test_baidu_full_choice(self):
        """百度OCR返回全形式 '选择题' → 保持 '选择题'"""
        assert normalize_question_type("选择题") == "选择题"

    def test_baidu_full_single(self):
        """百度OCR返回全形式 '单选题' → 保持 '单选题'"""
        assert normalize_question_type("单选题") == "单选题"

    def test_baidu_full_multiple(self):
        """百度OCR返回全形式 '多选题' → 保持 '多选题'"""
        assert normalize_question_type("多选题") == "多选题"

    def test_baidu_full_fill(self):
        """百度OCR返回全形式 '填空题' → 保持 '填空题'"""
        assert normalize_question_type("填空题") == "填空题"

    def test_baidu_full_judge(self):
        """百度OCR返回全形式 '判断题' → 保持 '判断题'"""
        assert normalize_question_type("判断题") == "判断题"

    def test_baidu_full_solution(self):
        """百度OCR返回全形式 '解答题' → 保持 '解答题'"""
        assert normalize_question_type("解答题") == "解答题"

    # ===== DB历史数字（数字输入） =====

    def test_db_int_1(self):
        """DB数字 1（Java定义=选择题）→ '选择题'"""
        assert normalize_question_type(1) == "选择题"

    def test_db_int_2(self):
        """DB数字 2（Java定义=多选题）→ '多选题'"""
        assert normalize_question_type(2) == "多选题"

    def test_db_int_3(self):
        """DB数字 3（Java定义=判断题）→ '判断题'"""
        assert normalize_question_type(3) == "判断题"

    def test_db_int_4(self):
        """DB数字 4（Java定义=填空题）→ '填空题'"""
        assert normalize_question_type(4) == "填空题"

    def test_db_int_5(self):
        """DB数字 5（Java定义=解答题）→ '解答题'"""
        assert normalize_question_type(5) == "解答题"

    # ===== 数字字符串输入 =====

    def test_digit_string_1(self):
        """数字字符串 '1' → 同数字 1"""
        assert normalize_question_type("1") == "选择题"

    def test_digit_string_2(self):
        """数字字符串 '2' → 同数字 2"""
        assert normalize_question_type("2") == "多选题"

    # ===== 未知题型 =====

    def test_unknown_none(self):
        """None → '未知'（不默认转解答题）"""
        assert normalize_question_type(None) == "未知"

    def test_unknown_empty_string(self):
        """空字符串 → '未知'"""
        assert normalize_question_type("") == "未知"

    def test_unknown_whitespace(self):
        """纯空白 → '未知'"""
        assert normalize_question_type("   ") == "未知"

    def test_unknown_random_string(self):
        """无法识别的字符串 → '未知'"""
        assert normalize_question_type("乱七八糟") == "未知"

    def test_unknown_int_99(self):
        """未定义数字 → '未知'（不默认转解答题）"""
        assert normalize_question_type(99) == "未知"

    # ===== 与 CHOICE_TYPES 兼容性 =====

    def test_normalized_choice_in_choice_types(self):
        """归一化后的选择题应在 CHOICE_TYPES 中"""
        for short_type in ["选择", "单选", "选择题", "单选题"]:
            normalized = normalize_question_type(short_type)
            assert normalized in CHOICE_TYPES, f"{short_type} → {normalized} 不在 CHOICE_TYPES"

    def test_normalized_multiple_in_choice_types(self):
        """归一化后的多选题应在 CHOICE_TYPES 中"""
        for short_type in ["多选", "多选题"]:
            normalized = normalize_question_type(short_type)
            assert normalized in CHOICE_TYPES, f"{short_type} → {normalized} 不在 CHOICE_TYPES"

    def test_normalized_db_int_1_in_choice_types(self):
        """DB数字 1 归一化后应在 CHOICE_TYPES 中"""
        assert normalize_question_type(1) in CHOICE_TYPES

    # ===== 不兼容示例（修复前的 bug） =====

    def test_fix_bug_short_choice_not_in_choice_types(self):
        """修复前：'选择' not in CHOICE_TYPES → True（误判）
        修复后：normalize_question_type('选择') → '选择题' ∈ CHOICE_TYPES"""
        # 修复前的错误行为
        assert "选择" not in CHOICE_TYPES  # 这是问题根源
        # 修复后的正确行为
        assert normalize_question_type("选择") in CHOICE_TYPES

    def test_fix_bug_db_int_not_in_choice_types(self):
        """修复前：DB数字 1 not in CHOICE_TYPES → True（误判）
        修复后：normalize_question_type(1) → '选择题' ∈ CHOICE_TYPES"""
        assert 1 not in CHOICE_TYPES  # 这是问题根源
        assert normalize_question_type(1) in CHOICE_TYPES
