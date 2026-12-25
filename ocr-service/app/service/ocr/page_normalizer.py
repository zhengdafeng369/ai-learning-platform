"""Cheap page geometry normalization that must happen before both OCR providers.

EXIF orientation is the only rotation signal available without a model.  The
caller rotates the decoded BGR array *before* sending it to local/Volcano cut,
so crop boxes and saved slices stay in one coordinate system.
"""
from __future__ import annotations

import cv2


_EXIF_ORIENTATION = 274
_ORIENTATION_TO_CV = {2: None, 3: cv2.ROTATE_180, 4: None, 5: cv2.ROTATE_90_COUNTERCLOCKWISE,
                      6: cv2.ROTATE_90_CLOCKWISE, 7: cv2.ROTATE_90_CLOCKWISE, 8: cv2.ROTATE_90_COUNTERCLOCKWISE}


def exif_rotate(image, path):
    """Apply EXIF orientation to a decoded BGR image; return the same image on uncertainty."""
    if image is None:
        return image
    try:
        from PIL import Image
        with Image.open(path) as source:
            orientation = int(source.getexif().get(_EXIF_ORIENTATION, 1) or 1)
        if orientation in (5, 7):
            image = cv2.flip(image, -1)
            orientation = 6 if orientation == 5 else 8
        rotation = _ORIENTATION_TO_CV.get(orientation)
        return cv2.rotate(image, rotation) if rotation is not None else image
    except Exception:
        # EXIF is an optimization; a missing/corrupt tag must never fail OCR.
        return image
