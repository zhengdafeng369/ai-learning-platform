# app/service/ocr/aliyun_vision/preprocess.py
"""切题前的图像预处理（增强对比度 + 最小宽度）。"""
from app.core.logger import logger
from .settings import AliyunSettings


def preprocess_for_ocr(image_bytes: bytes) -> bytes:
    if not AliyunSettings.PREPROCESS_ENABLED or not image_bytes:
        return image_bytes
    try:
        import cv2
        import numpy as np
        arr = np.frombuffer(image_bytes, dtype=np.uint8)
        img = cv2.imdecode(arr, cv2.IMREAD_COLOR)
        if img is None:
            return image_bytes

        h, w = img.shape[:2]
        # 1. 宽度不够则放大
        min_width = AliyunSettings.PREPROCESS_MIN_WIDTH
        if 0 < w < min_width:
            scale = min_width / w
            img = cv2.resize(img, (min_width, int(h * scale)), interpolation=cv2.INTER_CUBIC)

        # 2. 转为 LAB 色彩空间，提取亮度通道 L 做 CLAHE 增强（保留颜色，只增强对比度）
        lab = cv2.cvtColor(img, cv2.COLOR_BGR2LAB)
        l, a, b = cv2.split(lab)
        clahe = cv2.createCLAHE(clipLimit=2.0, tileGridSize=(8, 8))
        l = clahe.apply(l)
        enhanced_img = cv2.cvtColor(cv2.merge((l, a, b)), cv2.COLOR_LAB2BGR)

        ok, buf = cv2.imencode(".jpg", enhanced_img, [int(cv2.IMWRITE_JPEG_QUALITY), AliyunSettings.PREPROCESS_JPEG_QUALITY])
        if ok:
            logger.info("切题预处理完成: %dKB -> %dKB (应用对比度增强)", len(image_bytes) // 1024, len(buf.tobytes()) // 1024)
            return buf.tobytes()
        return image_bytes
    except Exception as e:
        logger.warning("切题预处理异常，回退原图: %s", e)
        return image_bytes