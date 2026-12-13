"""主观题手写作答提取的灰度开关测试。"""

from app.core.config import config
from app.service.ocr.ocr_service import _clean_handwriting_answer, _pick_student_answer


def test_choice_answer_still_extracts_letters():
    assert _pick_student_answer("选择", "A．x=1  B．x=2", full_answer=True) == "AB"


def test_judgment_answer_still_extracts_mark():
    assert _pick_student_answer("判断", "√", full_answer=True) == "√"


def test_subjective_is_empty_when_switch_off(monkeypatch):
    monkeypatch.setattr(config.ocr, "HANDWRITING_FULL_ANSWER", False, raising=False)
    assert _pick_student_answer("填空题", "x=3") == ""


def test_subjective_can_be_disabled_explicitly():
    assert _pick_student_answer("解答题", "解：x=3", full_answer=False) == ""


def test_subjective_keeps_text_when_enabled():
    text = "解：由题意得\n2x+3=7\n所以 x=2"
    assert _pick_student_answer("解答题", text, full_answer=True) == text


def test_subjective_drops_figure_ticks_and_page_noise():
    text = "\n".join(["0", "5", "10", "第 2 页 共 4 页", "12 分", "答案是 42"])
    assert _clean_handwriting_answer(text) == "答案是 42"


def test_subjective_answer_is_truncated():
    assert len(_clean_handwriting_answer("a" * 900)) == 600


def test_unknown_type_stays_empty():
    assert _pick_student_answer("未知", "随便写的内容", full_answer=True) == ""
