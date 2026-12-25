"""EXIF orientation is normalized before OCR/crop coordinates are produced."""
import tempfile
import unittest
from pathlib import Path

import cv2
import numpy as np
from PIL import Image

from app.service.ocr.page_normalizer import exif_rotate


class PageNormalizerTest(unittest.TestCase):
    def test_exif_orientation_6_rotates_clockwise(self):
        pixels = np.zeros((10, 20, 3), dtype=np.uint8)
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "portrait.jpg"
            image = Image.fromarray(cv2.cvtColor(pixels, cv2.COLOR_BGR2RGB))
            exif = image.getexif()
            exif[274] = 6
            image.save(path, exif=exif)
            rotated = exif_rotate(pixels, str(path))
        self.assertEqual(rotated.shape[:2], (20, 10))
        self.assertIsNotNone(rotated)

    def test_missing_file_is_safe(self):
        pixels = np.zeros((3, 4, 3), dtype=np.uint8)
        self.assertIs(exif_rotate(pixels, "does-not-exist.jpg"), pixels)


if __name__ == "__main__":
    unittest.main()
