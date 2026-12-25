"""Guard rails for tuned subject/essay grading details during OCR pipeline changes."""
from pathlib import Path

from app.service.ocr.choice_answers import normalize_question_type
from app.service.ocr.document_paper import document_quality
from app.service.ocr.question_matching import type_family
from app.service.ocr.subject_rules import subject_rule


def test_chinese_and_english_grading_rules_are_preserved():
    assert "作文分内容、结构和语言评价" in subject_rule("Chinese", "grading")
    assert "写作按任务完成度、组织和语言评分" in subject_rule("English", "grading")
    assert "接受符合语境的英美变体" in subject_rule("English", "grading")
    assert "不得编造" in subject_rule("Chinese", "grading")


def test_english_essay_prompt_keeps_tuned_bands_weights_and_rules():
    prompt = (Path(__file__).resolve().parents[2] / "backend" / "src" / "main"
              / "resources" / "prompts" / "essay-review.md").read_text(encoding="utf-8")
    assert "评分标准" in prompt
    assert "内容要点" in prompt and "语言准确性" in prompt
    assert "词汇与句式" in prompt and "篇章连贯" in prompt
    assert "部分偏题" in prompt
    assert "严重偏题" in prompt
    assert "词数" in prompt and "0 分" in prompt


def test_writing_type_stays_in_subjective_family():
    assert normalize_question_type("写作题") == "作文题"
    assert normalize_question_type("书面表达") == "作文题"
    assert type_family("作文题") == "subjective"


def test_quality_gate_reports_declared_vs_actual_counts():
    groups = [{
        "title": "第一节", "questions": [{"no": 1}, {"no": 2}],
        "declared_count": 3,
    }]
    quality = document_quality(groups, 3)
    assert quality["ok"] is False
    assert quality["declared_total"] == 3
    assert quality["actual_total"] == 2
    assert any("声明 3 题，实际 2 题" in issue for issue in quality["issues"])
