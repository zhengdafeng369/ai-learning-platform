"""火山整页切题失败 → 千问网页版备用链路测试（不调真实接口）。"""
import numpy as np

import app.service.ocr.volcengine_cut as cut_mod
from app.service.ocr import ocr_service


def _fake_image():
    return np.full((100, 80, 3), 255, dtype=np.uint8)


def _raise(*args, **kwargs):
    raise RuntimeError("cut down")


def _patch_seed_env(monkeypatch, tmp_path):
    """隔离火山单页识别所需的文件/图像/图形副作用。"""
    monkeypatch.setattr(ocr_service, "web_recovery_enabled", lambda: True)
    monkeypatch.setattr(ocr_service.OCRService, "_safe_imread",
                        staticmethod(lambda path: (_fake_image(), False)))
    monkeypatch.setattr(ocr_service.OCRService, "_encode_crop_to_png_bytes",
                        staticmethod(lambda image: b"png"))
    monkeypatch.setattr(ocr_service.OCRService, "_make_crop_batch_dir",
                        staticmethod(lambda subject: tmp_path))
    monkeypatch.setattr(ocr_service, "_attach_figure_context", lambda *a, **k: False)
    monkeypatch.setattr(ocr_service, "_transcribe_missing_options", lambda *a, **k: None)


def test_seed_page_qwen_fallback_normalizes_and_returns(monkeypatch):
    calls = {}

    def fake_recognize(**kwargs):
        calls.update(kwargs)
        return {"success": True, "questions": [
            {"number": "1", "content": "题干", "options": []},
            {"number": "2", "content": "题干2", "options": []},
        ]}

    monkeypatch.setattr(ocr_service.OCRService, "recognize", staticmethod(fake_recognize))

    result = ocr_service.OCRService._seed_page_qwen_fallback(
        "/tmp/page.png", 3, subject="Math", enable_handwriting=True, token_collector=None)

    assert calls["engine"] == "qwen_web"
    assert calls["image_paths"] == ["/tmp/page.png"]
    assert [q["page_index"] for q in result] == [3, 3]
    assert [q["global_id"] for q in result] == ["qwen_backup_p3_q1", "qwen_backup_p3_q2"]
    assert all(q["anchor_source"] == "qwen_web" for q in result)


def test_seed_page_qwen_fallback_returns_empty_on_failure(monkeypatch):
    monkeypatch.setattr(ocr_service.OCRService, "recognize",
                        staticmethod(lambda **_: {"success": False, "questions": []}))
    assert ocr_service.OCRService._seed_page_qwen_fallback(
        "/tmp/p.png", 0, subject="", enable_handwriting=False, token_collector=None) == []


def test_seed_page_qwen_fallback_swallows_exception(monkeypatch):
    def boom(**_):
        raise RuntimeError("qwen down")

    monkeypatch.setattr(ocr_service.OCRService, "recognize", staticmethod(boom))
    assert ocr_service.OCRService._seed_page_qwen_fallback(
        "/tmp/p.png", 0, subject="", enable_handwriting=False, token_collector=None) == []


def test_volcengine_falls_back_when_page_fails(monkeypatch, tmp_path):
    _patch_seed_env(monkeypatch, tmp_path)
    monkeypatch.setattr(cut_mod, "cut_page", _raise)
    monkeypatch.setattr(ocr_service.OCRService, "recognize", staticmethod(
        lambda **_: {"success": True, "questions": [{"number": "1", "content": "兜底", "options": []}]}))

    result = ocr_service.OCRService._recognize_with_seed(
        ["/tmp/page.png"], split_questions=True, subject="Math")

    assert result["success"] is True
    assert result["failed_pages"] == []
    assert result["questions"][0]["content"] == "兜底"
    assert result["questions"][0]["anchor_source"] == "qwen_web"


def test_volcengine_no_fallback_when_page_succeeds(monkeypatch, tmp_path):
    _patch_seed_env(monkeypatch, tmp_path)
    monkeypatch.setattr(cut_mod, "cut_page", lambda *a, **k: {"questions": [
        {"number": "1", "content": "火山题干", "options": [], "bbox": [0, 0, 10, 10], "type": "选择"}]})
    called = {"qwen": False}

    def fake_recognize(**_):
        called["qwen"] = True
        return {"success": True, "questions": []}

    monkeypatch.setattr(ocr_service.OCRService, "recognize", staticmethod(fake_recognize))

    result = ocr_service.OCRService._recognize_with_seed(
        ["/tmp/page.png"], split_questions=True, subject="Math")

    assert result["success"] is True
    assert result["questions"][0]["content"] == "火山题干"
    assert called["qwen"] is False


def test_volcengine_fallback_disabled(monkeypatch, tmp_path):
    _patch_seed_env(monkeypatch, tmp_path)
    monkeypatch.setattr(ocr_service, "web_recovery_enabled", lambda: False)
    monkeypatch.setattr(cut_mod, "cut_page", _raise)
    monkeypatch.setattr(ocr_service.OCRService, "recognize", staticmethod(
        lambda **_: {"success": True, "questions": [{"number": "1", "content": "x"}]}))

    result = ocr_service.OCRService._recognize_with_seed(
        ["/tmp/page.png"], split_questions=True, subject="Math")

    assert result["success"] is False
    assert result["failed_pages"] == [1]
