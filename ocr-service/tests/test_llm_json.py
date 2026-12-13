"""parse_loose_json 健壮性本地测试。

覆盖 DeepSeek 真实返回的各种噪声形态：
1. 干净 JSON
2. ```json ... ``` markdown 代码块包裹
3. 前后带说明文字
4. 字符串内含换行/tab 控制字符
5. 被 max_tokens 截断的半截 JSON
6. 空/None
"""
from app.service.ocr.llm_json import parse_loose_json


class TestCleanJson:
    def test_simple_dict(self):
        assert parse_loose_json('{"reason": "平衡常数定义混淆"}') == {"reason": "平衡常数定义混淆"}

    def test_nested_dict(self):
        raw = '{"a": {"b": 1, "c": [1, 2, 3]}}'
        assert parse_loose_json(raw) == {"a": {"b": 1, "c": [1, 2, 3]}}

    def test_list(self):
        assert parse_loose_json('[1, 2, 3]') == [1, 2, 3]


class TestMarkdownWrapping:
    def test_json_code_block(self):
        raw = '```json\n{"reason": "概念混淆"}\n```'
        assert parse_loose_json(raw) == {"reason": "概念混淆"}

    def test_plain_code_block(self):
        raw = '```\n{"reason": "概念混淆"}\n```'
        assert parse_loose_json(raw) == {"reason": "概念混淆"}

    def test_code_block_with_extra_whitespace(self):
        raw = '   ```json\n   {"reason": "概念混淆"}\n   ```   '
        assert parse_loose_json(raw) == {"reason": "概念混淆"}


class TestPrePostText:
    def test_prepended_explanation(self):
        raw = '好的，以下是错因分析结果：\n{"reason": "平衡常数表达式记忆错误"}'
        assert parse_loose_json(raw) == {"reason": "平衡常数表达式记忆错误"}

    def test_appended_explanation(self):
        raw = '{"reason": "概念混淆"}\n希望对您有帮助！'
        assert parse_loose_json(raw) == {"reason": "概念混淆"}

    def test_wraps_with_other_json_like_text(self):
        raw = '一些说明 {"reason": "A"} 中间 {"other": "B"} 结尾'
        # 应提取第一个平衡的 {...}
        assert parse_loose_json(raw) == {"reason": "A"}


class TestControlChars:
    def test_newline_in_string_value(self):
        # DeepSeek 返回字符串里直接带换行（未转义）
        raw = '{"reason": "第一行\n第二行"}'
        result = parse_loose_json(raw)
        assert result == {"reason": "第一行\n第二行"}

    def test_tab_in_string_value(self):
        raw = '{"reason": "A\tB"}'
        result = parse_loose_json(raw)
        assert result == {"reason": "A\tB"}


class TestTruncatedJson:
    def test_truncated_missing_brace(self):
        # max_tokens 截断：缺右括号
        raw = '{"reason": "平衡常数表达式中可以是任一浓度，这是错误的'
        result = parse_loose_json(raw)
        # 应能补全并解析出 reason
        assert isinstance(result, dict)
        assert "reason" in result
        assert "平衡常数" in result["reason"]

    def test_truncated_missing_both_braces(self):
        raw = '{"reason": "学生混淆了平衡常数与反应速率的概念，'
        result = parse_loose_json(raw)
        assert isinstance(result, dict)
        assert "reason" in result


class TestEdgeCases:
    def test_none_returns_none(self):
        assert parse_loose_json(None) is None

    def test_empty_string_returns_none(self):
        assert parse_loose_json("") is None

    def test_non_json_text_returns_none(self):
        assert parse_loose_json("抱歉，我无法分析这道题") is None

    def test_malformed_json_returns_none(self):
        assert parse_loose_json("{invalid json}") is None
