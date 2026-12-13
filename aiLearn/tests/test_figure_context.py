"""切题API图形检测结果到图形描述的链路测试（不调真实接口）。"""
import numpy as np

from app.service.ocr import ocr_service
from app.service.ocr.volcengine_cut import _figure_regions


def _figure(class_name, score, box):
    x1, y1, x2, y2 = box
    return {
        "class_name": class_name,
        "score": score,
        "figure_points": [{"x": x1, "y": y1}, {"x": x2, "y": y1},
                          {"x": x2, "y": y2}, {"x": x1, "y": y2}],
    }


def test_figure_regions_keep_chart_and_drop_background():
    regions = _figure_regions([
        _figure(5, 0.93, (10, 20, 110, 220)),
        _figure(11, 0.99, (0, 0, 800, 1200)),
        _figure(4, 0.2, (0, 0, 5, 5)),
    ])
    assert [r["class_name"] for r in regions] == ["柱状图"]
    assert regions[0]["bbox"] == [10, 20, 110, 220]


def test_attach_figure_context_saves_crop_and_description(tmp_path, monkeypatch):
    described = {}

    class FakeClient:
        vision_available = True

        def describe_figure(self, image_base64, subject_type="通用", token_collector=None):
            described["subject"] = subject_type
            described["prefix"] = image_base64[:30]
            return "横坐标为温度，纵坐标为转化率，曲线先升后降"

    monkeypatch.setattr(ocr_service.OCRService, "_get_aliyun_client", classmethod(lambda cls: FakeClient()))
    image = np.full((300, 400, 3), 255, dtype=np.uint8)
    question = {"number": 3, "content": "如图，下列说法正确的是()", "crop_path": None,
                "figures": [{"class_name": "坐标图", "score": 0.9, "bbox": [10, 10, 200, 150]}]}

    ok = ocr_service._attach_figure_context(image, question, tmp_path, 1, "5")

    assert ok is True
    assert described["subject"] == "通用"  # 坐标图走通用提示词，而不是化学仪器话术
    assert described["prefix"].startswith("data:image/png;base64,")
    assert question["figure_paths"] == [str(tmp_path / "p1_第3题_图1.png")]
    assert (tmp_path / "p1_第3题_图1.png").exists()
    assert question["use_figure_description"] is True
    assert "横坐标为温度" in question["figure_description"]


def test_attach_figure_context_falls_back_to_question_crop(tmp_path, monkeypatch):
    class FakeClient:
        vision_available = True

        def describe_figure(self, image_base64, subject_type="通用", token_collector=None):
            return "装置图：左侧烧杯，右侧导管"

    monkeypatch.setattr(ocr_service.OCRService, "_get_aliyun_client", classmethod(lambda cls: FakeClient()))
    crop = tmp_path / "p2_第18题.png"
    import cv2
    cv2.imwrite(str(crop), np.full((80, 120, 3), 255, dtype=np.uint8))
    question = {"number": 18, "content": "根据下图装置回答问题", "crop_path": str(crop), "figures": []}

    assert ocr_service._attach_figure_context(np.zeros((10, 10, 3), np.uint8), question, tmp_path, 2, "5") is True
    assert "装置图" in question["figure_description"]


def test_attach_figure_context_montage_for_option_diagrams(tmp_path, monkeypatch):
    """选择题的四个选项都是图时，必须拼成一张带编号的图再描述。"""
    captured = {}

    class FakeClient:
        vision_available = True

        def analyze_paper(self, image_base64, prompt, token_collector=None, stage="vision", max_tokens=None):
            captured["prompt"] = prompt
            captured["is_png"] = image_base64.startswith("data:image/png;base64,")
            return "1：横轴温度，曲线先升后降；2：横轴压强，曲线单调上升"

    monkeypatch.setattr(ocr_service.OCRService, "_get_aliyun_client", classmethod(lambda cls: FakeClient()))
    image = np.full((400, 800, 3), 250, dtype=np.uint8)
    question = {"number": 18, "content": "下列示意图正确的是()", "crop_path": None,
                "figures": [{"class_name": "坐标图", "score": 0.9, "bbox": [10 + i * 190, 10, 190 + i * 190, 200]}
                            for i in range(4)]}

    assert ocr_service._attach_figure_context(image, question, tmp_path, 2, "5") is True
    assert len(question["figure_paths"]) == 4
    assert "已按阅读顺序" in captured["prompt"] and "4 个图形区域" in captured["prompt"]
    assert captured["is_png"] is True
    assert question["use_figure_description"] is True


def test_transcribe_missing_options_fills_formula_options(tmp_path, monkeypatch):
    """公式选项行被切题API漏识别时，用视觉模型转写补回。"""
    import cv2

    class FakeClient:
        vision_available = True

        def analyze_paper(self, image_base64, prompt, token_collector=None, stage="vision", max_tokens=None):
            assert stage == "vision_options"
            return '```json\n{"options":[{"letter":"A","text":"$\\\\frac{1}{K}$"},' \
                   '{"letter":"B","text":"$K^{2}$"},{"letter":"C","text":"$K^{-2}$"},' \
                   '{"letter":"D","text":"$K^{\\\\frac{1}{2}}$"}]}\n```'

    monkeypatch.setattr(ocr_service.OCRService, "_get_aliyun_client", classmethod(lambda cls: FakeClient()))
    crop = tmp_path / "p0_第3题.png"
    cv2.imwrite(str(crop), np.full((60, 200, 3), 255, dtype=np.uint8))
    question = {"number": 3, "type": "选择", "content": "平衡常数 K'为()", "crop_path": str(crop)}

    assert ocr_service._transcribe_missing_options(question) is True
    assert [o["label"] for o in question["options"]] == ["A", "B", "C", "D"]
    assert question["options"][2]["text"] == "$K^{-2}$"


def test_transcribe_missing_options_ignores_existing_and_empty(tmp_path, monkeypatch):
    question = {"number": 2, "type": "选择",
                "content": "下列说法正确的是()\nA. 甲\nB. 乙", "crop_path": None}
    assert ocr_service._transcribe_missing_options(question) is False
    assert question.get("options") is None

    class FakeClient:
        vision_available = True

        def analyze_paper(self, image_base64, prompt, token_collector=None, stage="vision", max_tokens=None):
            return '{"options":[]}'

    monkeypatch.setattr(ocr_service.OCRService, "_get_aliyun_client", classmethod(lambda cls: FakeClient()))
    import cv2
    crop = tmp_path / "p1_第4题.png"
    cv2.imwrite(str(crop), np.full((40, 80, 3), 255, dtype=np.uint8))
    plain = {"number": 4, "type": "选择", "content": "选项缺失的题()", "crop_path": str(crop)}
    assert ocr_service._transcribe_missing_options(plain) is False
    assert plain.get("options") is None


def test_transcribe_missing_options_when_only_letters_returned(tmp_path, monkeypatch):
    """切题API只回 A./B./C./D. 没有公式时，必须补全并清掉空的字母行。"""
    import cv2

    class FakeClient:
        vision_available = True

        def analyze_paper(self, image_base64, prompt, token_collector=None, stage="vision", max_tokens=None):
            return '{"options":[{"letter":"A","text":"$\\\\frac{1}{K}$"},{"letter":"B","text":"$K^{2}$"}]}'

    monkeypatch.setattr(ocr_service.OCRService, "_get_aliyun_client", classmethod(lambda cls: FakeClient()))
    crop = tmp_path / "p0_第3题.png"
    cv2.imwrite(str(crop), np.full((60, 200, 3), 255, dtype=np.uint8))
    question = {"number": 3, "type": "选择",
                "content": "平衡常数 K'为()\nA.\nB.\nC.\nD.$K^{-\\frac{1}{2}}$", "crop_path": str(crop)}

    assert ocr_service._transcribe_missing_options(question) is True
    assert [o["label"] for o in question["options"]] == ["A", "B"]
    assert question["content"] == "平衡常数 K'为()"


def test_attach_figure_context_skips_plain_text_question(tmp_path, monkeypatch):
    question = {"number": 5, "content": "计算平衡常数 K", "crop_path": None, "figures": []}
    assert ocr_service._attach_figure_context(np.zeros((10, 10, 3), np.uint8), question, tmp_path, 1, "5") is False
