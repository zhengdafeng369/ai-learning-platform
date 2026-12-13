"""_clean_latex_boundaries 本地测试。"""
from app.service.ocr.volcengine_cut import _clean_latex_boundaries


class TestLatexBoundary:
    def test_adjacent_inline_formulas_split(self):
        """两个相邻行内公式拼接 → 插入空格分隔。"""
        raw = "$H_2(g)+S(s)⇌H_2S(g)$$K_1S(s)+O_2(g)⇌SO_2(g)$"
        expected = "$H_2(g)+S(s)⇌H_2S(g)$ $K_1S(s)+O_2(g)⇌SO_2(g)$"
        assert _clean_latex_boundaries(raw) == expected

    def test_normal_block_formula_unchanged(self):
        """正常块级公式 $$...$$ 不应被改动。"""
        raw = "题目内容 $$E=mc^2$$ 后续文字"
        assert _clean_latex_boundaries(raw) == raw

    def test_inline_formula_with_space_unchanged(self):
        """公式间已有空格 → 不重复插入。"""
        raw = "$A$ $B$"
        assert _clean_latex_boundaries(raw) == raw

    def test_single_inline_formula_unchanged(self):
        """单个行内公式 → 不变。"""
        raw = "题干 $H_2O$ 后续"
        assert _clean_latex_boundaries(raw) == raw

    def test_empty_string(self):
        assert _clean_latex_boundaries("") == ""
        assert _clean_latex_boundaries(None) is None

    def test_real_screenshot_case(self):
        """截图中的真实 case：page4 的公式拼接。"""
        raw = "4. 已知下列反应在某温度下的平衡常数：$H_2(g)+S(s)⇌H_2S(g)$$K_1S(s)+O_2(g)⇌SO_2(g)$"
        result = _clean_latex_boundaries(raw)
        assert "$ $K_1S(s)" in result
        assert "$$K_1S(s)" not in result  # 不再被误判为块级公式
