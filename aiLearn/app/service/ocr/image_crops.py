"""试卷图片读入、裁切与编码。

使用 OpenCV 在同一像素坐标系中处理整页和切片；保留题型对应的外扩规则，
让本地 OCR 和云端 OCR 使用一致的图像输入。
"""

import base64
from pathlib import Path
from typing import Optional, Tuple

import cv2
import numpy as np
from PIL import Image

from app.core.config import config
from app.core.logger import logger

MAX_IMAGE_PIXELS = config.ocr.MAX_IMAGE_PIXELS
PAD_RATIO_CHOICE = config.ocr.PAD_RATIO_CHOICE        # 选择题外扩比例（相对切题框短边）
PAD_MIN_CHOICE = config.ocr.PAD_MIN_CHOICE            # 选择题最小外扩
PAD_TOP_EXTRA_CHOICE = config.ocr.PAD_TOP_EXTRA_CHOICE  # 选择题顶部额外外扩
PAD_RATIO_SUBJECTIVE = config.ocr.PAD_RATIO_SUBJECTIVE
PAD_MIN_SUBJECTIVE = config.ocr.PAD_MIN_SUBJECTIVE
PAD_TOP_EXTRA_SUBJECTIVE = config.ocr.PAD_TOP_EXTRA_SUBJECTIVE
MIN_CROP_SIDE = config.ocr.MIN_CROP_SIDE      # 切片短边低于此值则上采样
UPSCALE_TARGET = config.ocr.UPSCALE_TARGET    # 上采样后短边目标
CROP_MIN_INK_RATIO = config.ocr.CROP_MIN_INK_RATIO  # 裁剪图"有墨迹"判定阈值


def _safe_imread(
    image_path: str, max_pixels: int = MAX_IMAGE_PIXELS
) -> Tuple[Optional[np.ndarray], bool]:
    """
    安全读图：超过 max_pixels 时等比例缩小

    【为什么需要】
    cv2.imread 一张 5000×8000 的图占 120MB 内存，10 个并发请求就 1.2GB，
    足以让容器 OOM 被 kill。缩小到 20MP 以下可以把内存控制在 60MB/图。

    【返回 (image, was_resized)】
    - was_resized=True 时，调用方需要用缩小后的图重新生成 bytes
      （否则阿里云切题返回的坐标是基于原图的，跟缩小图不匹配）
    - was_resized=False 时，可以直接用原文件 bytes，省一次 encode

    Args:
        image_path: 图片路径
        max_pixels: 最大像素数（高×宽）

    Returns:
        (image 或 None, 是否缩小过)
    """
    # JPEG 解码器可以直接输出缩小后的像素。先读文件头，避免给超大
    # 扫描件分配全分辨率数组。选择仍能保留目标像素量的缩放档位。
    mode = cv2.IMREAD_COLOR
    try:
        with Image.open(image_path) as header:
            area = header.width * header.height
            if header.format == "JPEG":
                for divisor, reduced in ((8, cv2.IMREAD_REDUCED_COLOR_8),
                                         (4, cv2.IMREAD_REDUCED_COLOR_4),
                                         (2, cv2.IMREAD_REDUCED_COLOR_2)):
                    if area >= max_pixels * divisor * divisor:
                        mode = reduced
                        break
    except (OSError, ValueError):
        # 图片头无法读取时交给 OpenCV 路径判断能否解码。
        pass
    image = cv2.imread(image_path, mode)
    if image is None:
        return None, False

    h, w = image.shape[:2]
    if h * w <= max_pixels:
        return image, mode != cv2.IMREAD_COLOR

    # 等比例缩小，保持长宽比
    ratio = (max_pixels / (h * w)) ** 0.5
    new_w = max(1, int(w * ratio))
    new_h = max(1, int(h * ratio))
    logger.info(
        "⚠️ 图片过大 %dx%d (%.1fMP) → %dx%d (%.1fMP)，缩放 %.1f%%",
        w, h, h * w / 1e6, new_w, new_h, new_w * new_h / 1e6, ratio * 100,
    )
    resized = cv2.resize(image, (new_w, new_h), interpolation=cv2.INTER_AREA)
    return resized, True



def _upscale_if_small(
    crop: np.ndarray,
    min_side: int = MIN_CROP_SIDE,
    target: int = UPSCALE_TARGET,
) -> Optional[np.ndarray]:
    """
    小切片按需上采样 + 轻度锐化（夸克场景：只放大、只轻锐化）

    【为什么】整页缩到 20MP 后，按坐标切出的单题小图可能短边不足，
    OCR 与视觉模型在小字上识别率骤降。夸克已做高清化，这里只做"尺寸进区间"，
    放大倍数封顶 3x（再大不创造信息只会糊）。

    【刻意不做】deskew / 二值化 / CLAHE / 去噪——夸克已做完，叠加=过度处理且伤手写笔画。
    """
    if crop is None:
        return None
    try:
        h, w = crop.shape[:2]
        short = min(h, w)
        if short <= 0 or short >= min_side:
            return crop
        factor = min(3.0, target / short)
        if factor <= 1.0:
            return crop
        up = cv2.resize(crop, (int(w * factor), int(h * factor)),
                        interpolation=cv2.INTER_LANCZOS4)
        # 轻度 unsharp mask：幅度保守，避免放大噪点
        blur = cv2.GaussianBlur(up, (0, 0), 1.0)
        up = cv2.addWeighted(up, 1.35, blur, -0.35, 0)
        return up
    except Exception as e:
        logger.warning("上采样失败（退回原图）: %s", e)
        return crop



def _crop_has_ink(crop: np.ndarray, min_ratio: float = CROP_MIN_INK_RATIO) -> bool:
    """判断裁剪图是否"有墨迹"（非纯白）。用于放宽图形描述触发时排除空白裁片。"""
    if crop is None:
        return False
    try:
        gray = cv2.cvtColor(crop, cv2.COLOR_BGR2GRAY) if crop.ndim == 3 else crop
        ink = np.count_nonzero(gray < 200)
        return (ink / gray.size) >= min_ratio
    except Exception:
        # 判断异常时保守按"有内容"处理，宁可调一次模型也别漏补
        return True



def _crop_by_position(
    pos: Optional[dict],
    image: np.ndarray,
    is_choice: bool = False,
    pad_ratio: Optional[float] = None,
    pad_min: Optional[int] = None,
    pad_top_extra: Optional[int] = None,
    upscale: bool = True,
) -> Optional[np.ndarray]:
    """
    根据 position 字典从图片中裁剪区域（夸克场景：外扩 + 按需上采样 + 返回副本）

    【本版新增】
    - 外扩 padding：阿里云切题框紧贴文字，上标/左括号/选项首字常贴在框边或略出框，
      直接切会削掉首尾——这是"题干/选项开头缺一截"的一个真实来源（不是接口没返回）。
    - 按需上采样：见 _upscale_if_small。
    - 返回 .copy()：原实现返回的是 numpy 视图，下游放大/编码时不独立；显式 copy 更安全。

    Args:
        pos: {"x": int, "y": int, "width": int, "height": int}，可为 None
        image: 原始图片（np.ndarray，必须与送切题的 bytes 来自同一内存数组）
        pad_ratio: 外扩比例（相对框短边）
        pad_min: 外扩最小像素
        upscale: 是否对小切片上采样

    Returns:
        裁剪后的图像数组，坐标无效时返回 None
    """
    if not pos or image is None:
        return None
    try:
        # 获取图片尺寸（前两个维度是 高、宽）
        img_h, img_w = image.shape[:2]

        # 从字典取坐标（负数在下面的 max(0, ...) 中夹到 0）
        x = int(pos.get("x", 0))
        y = int(pos.get("y", 0))
        w = int(pos.get("width", 0))
        h = int(pos.get("height", 0))

        # 宽高必须为正，否则说明坐标不可信
        if w <= 0 or h <= 0:
            return None

        # 按题型选外扩参数：选择题极小(防串题) / 解答题较大+顶部保护(防切顶行)
        # 调用方显式传入 pad_ratio/pad_min/pad_top_extra 时以传入值为准（None 才按题型取默认）
        if is_choice:
            _pad_ratio = PAD_RATIO_CHOICE if pad_ratio is None else pad_ratio
            _pad_min = PAD_MIN_CHOICE if pad_min is None else pad_min
            _pad_top_extra = PAD_TOP_EXTRA_CHOICE if pad_top_extra is None else pad_top_extra
        else:
            _pad_ratio = PAD_RATIO_SUBJECTIVE if pad_ratio is None else pad_ratio
            _pad_min = PAD_MIN_SUBJECTIVE if pad_min is None else pad_min
            _pad_top_extra = PAD_TOP_EXTRA_SUBJECTIVE if pad_top_extra is None else pad_top_extra

        # 外扩：按比例 + 最小值，再夹到图内边界
        # 顶部额外多留 _pad_top_extra，专门护住题号/多行题干第一行/上标（防"顶上一行被切掉"）
        pad = max(_pad_min, _pad_ratio * min(w, h))
        pad_top = pad + _pad_top_extra
        x1 = int(max(0, x - pad))
        y1 = int(max(0, y - pad_top))
        x2 = int(min(img_w, x + w + pad))
        y2 = int(min(img_h, y + h + pad))

        if x2 <= x1 or y2 <= y1:
            return None

        # numpy 切片裁剪后显式 copy（独立内存，便于后续放大/编码）
        crop = image[y1:y2, x1:x2].copy()
        if crop.size == 0:
            return None

        if upscale:
            crop = _upscale_if_small(crop)
        return crop
    except Exception as e:
        logger.warning("裁剪区域失败: %s", e)
        return None



def _encode_crop_to_png_bytes(crop: np.ndarray) -> Optional[bytes]:
    """将裁剪图无损编码为 PNG 字节流（切片落盘用，夸克场景替代 JPEG）"""
    if crop is None:
        return None
    try:
        ok, buf = cv2.imencode(".png", crop, [cv2.IMWRITE_PNG_COMPRESSION, 6])
        if not ok:
            return None
        return buf.tobytes()
    except Exception as e:
        logger.warning("PNG 编码失败: %s", e)
        return None



def _encode_crop_to_base64(crop: np.ndarray) -> Optional[str]:
    """将裁剪图编码为 data URI 格式的 Base64 字符串（用于视觉模型）

    【夸克场景：改用 PNG 无损】原 .jpg 有损块效应对小字、上下标、手写笔画伤害最大，
    等于在喂给视觉模型前先污染一次输入；夸克给的是高清输入，更不该二次有损压缩。
    ⚠️ 若阿里云客户端解析 data URI 时硬编码了 image/jpeg，请改为按 MIME 前缀通用解析，
       或在本行前缀与客户端侧保持一致（当前按标准 image/png 前缀输出）。
    """
    if crop is None:
        return None
    try:
        ok, buf = cv2.imencode(".png", crop, [cv2.IMWRITE_PNG_COMPRESSION, 6])
        if not ok:
            return None
        return "data:image/png;base64," + base64.b64encode(buf).decode()
    except Exception as e:
        logger.warning("Base64 编码失败: %s", e)
        return None


def question_crop_name(page_index: int, number) -> str:
    """切片文件名：p{页码}_第{题号}题.png。

    只用"页码 + 卷面题号"命名，不再带返回顺序 i{n}：两者并不一致
    （第 3 页第 1 个返回框是第 16 题），按序号命名时核对切片容易对错文件。
    """
    text = str(number)
    if text.startswith("qwen_"):
        return f"p{page_index}_qwen_第{text[len('qwen_'):]}题.png"
    return f"p{page_index}_第{text}题.png"


def question_crop_path(crop_dir, page_index: int, number) -> Path:
    """按题号生成切片路径，同页题号重复时追加 (2)、(3) 避免覆盖。"""
    directory = Path(crop_dir)
    path = directory / question_crop_name(page_index, number)
    if not path.exists():
        return path
    for seq in range(2, 100):
        candidate = directory / f"{path.stem}({seq}){path.suffix}"
        if not candidate.exists():
            return candidate
    return path
