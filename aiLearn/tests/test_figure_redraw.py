import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock

from PIL import Image

from app.service.ocr.task.figure_redraw import redraw_missing_figures


class FigureRedrawTests(unittest.TestCase):
    def test_redraws_geometry_beside_original_crop(self):
        service = Mock()
        service.describe_figure_layout.return_value = {
            "points": [[0.1, 0.2, "A"], [0.8, 0.2, "B"], [0.5, 0.8, "C"]],
            "segments": [[0, 1], [1, 2], [2, 0]],
        }
        question = {"figure_description": "三角形 ABC", "crop_path": "crop.png", "figure_paths": ["crop.png"]}
        table = {"figure_description": "一张表格", "table_expected": True}
        original = {"figure_description": "圆 O", "figure_paths": ["original.png"]}
        with tempfile.TemporaryDirectory() as folder:
            redraw_missing_figures([question, table, original], service, lambda: folder)
            with Image.open(question["figure_paths"][1]) as image:
                self.assertEqual(image.format, "PNG")
            self.assertEqual(question["figure_paths"][0], "crop.png")
            self.assertTrue(question["figure_redrawn"])
            service.describe_figure_layout.assert_called_once_with("三角形 ABC")

    def test_invalid_model_output_leaves_crop_intact(self):
        service = Mock()
        service.describe_figure_layout.return_value = {
            "points": [[0, 0, "A"], [1, 1, "B"]], "segments": [[0, 100]],
        }
        question = {"figure_description": "线段 AB", "crop_path": "crop.png", "figure_paths": ["crop.png"]}
        with tempfile.TemporaryDirectory() as folder:
            redraw_missing_figures([question], service, lambda: folder)
            self.assertEqual(question["figure_paths"], ["crop.png"])
            self.assertEqual(list(Path(folder).iterdir()), [])
