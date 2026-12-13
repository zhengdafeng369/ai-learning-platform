# pylint: skip-file
# ↑ 项目统一：跳过静态检查

"""
图片预处理工具模块
==================
功能：
    - 图片降噪处理（多种算法）
    - 自动切题处理（按题目区域分割）
    - 图片增强和优化
    - 光影去除、自动旋转

【与 adaptive_preprocessor.py 的分工】
- adaptive_preprocessor：自动化、按噪声分级的"一键预处理"
- 本模块（image_preprocessor）：提供细粒度的独立工具函数，
  以及更复杂的"切题"能力，供需要组合处理的场景使用
"""

# ============================================================
# 标准库导入
# ============================================================
from pathlib import Path
from typing import List, Tuple, Optional

# ============================================================
# 第三方库导入
# ============================================================
import cv2
import numpy as np

# ============================================================
# 项目内部导入
# ============================================================
from app.core.logger import logger


class ImagePreprocessor:
    """
    图片预处理类

    提供图片降噪、增强、切题等预处理功能，用于提高 OCR 识别准确率。
    所有方法都是 staticmethod，可直接通过类名调用。
    """

    def __init__(self):
        """
        初始化预处理配置

        注意：config 字典是给未来"可配置化"预留的，
        当前所有方法都使用显式参数，不读取这个字典。
        保留它是为了不破坏可能存在的下游调用（构造后修改 config）。
        """
        self.config = {
            "denoise": {
                "method": "bilateral",
                "strength": 3,
                "kernel_size": 5,
            },
            "sharpening": {
                "enabled": True,
                "strength": 1.5,
            },
            "threshold": {
                "enabled": False,
                "method": "adaptive",
                "block_size": 11,
                "c": 2,
            },
            "resize": {
                "enabled": False,
                "max_width": 2000,
                "max_height": 3000,
            },
        }

    # ========================================================================
    # 降噪处理模块
    # ========================================================================

    @staticmethod
    def denoise_bilateral(
        image: np.ndarray,
        d: int = 9,
        sigma_color: float = 75,
        sigma_space: float = 75
    ) -> np.ndarray:
        """
        双边滤波降噪（保留边缘）

        特点：降噪的同时保留边缘信息，适合处理有文字的图片。
        原理：同时考虑像素之间的颜色相似度和空间距离。

        Args:
            image: 输入图片（BGR 格式）
            d: 滤波直径（9-15 较好）
            sigma_color: 颜色空间标准差（越大，颜色相近的像素越容易被平均）
            sigma_space: 坐标空间标准差（越大，距离越远的像素越容易被平均）

        Returns:
            降噪后的图片
        """
        logger.debug("执行双边滤波降噪: d=%s, sigma_color=%s", d, sigma_color)
        return cv2.bilateralFilter(image, d, sigma_color, sigma_space)

    @staticmethod
    def denoise_gaussian(
        image: np.ndarray,
        kernel_size: Tuple[int, int] = (5, 5),
        sigma: float = 0
    ) -> np.ndarray:
        """
        高斯滤波降噪（平滑）

        特点：简单快速，但会模糊边缘。对文字图像慎用，容易糊字。

        Args:
            image: 输入图片
            kernel_size: 卷积核大小（必须是奇数），如 (3,3)、(5,5)
            sigma: 高斯核标准差（0 表示根据核大小自动计算）

        Returns:
            降噪后的图片
        """
        logger.debug("执行高斯滤波降噪: kernel=%s", kernel_size)
        return cv2.GaussianBlur(image, kernel_size, sigma)

    @staticmethod
    def denoise_median(image: np.ndarray, kernel_size: int = 5) -> np.ndarray:
        """
        中值滤波降噪（去椒盐噪声）

        特点：有效去除椒盐噪声，对文字边缘有较好保护。
        """
        logger.debug("执行中值滤波降噪: kernel=%s", kernel_size)
        return cv2.medianBlur(image, kernel_size)

    @staticmethod
    def denoise_nlm(
        image: np.ndarray,
        h: float = 10,
        template_window_size: int = 7,
        search_window_size: int = 21
    ) -> np.ndarray:
        """
        非局部均值降噪（效果最好，速度较慢）

        特点：降噪效果好，但计算量大。

        【性能警告】
        对 3000x2000 的图，本方法可能耗时 5-30 秒（取决于 CPU）。
        在批量处理或实时接口中慎用，除非离线批处理场景。

        Args:
            image: 输入图片
            h: 滤波强度（越大降噪越强，通常 5-15）
            template_window_size: 模板窗口大小
            search_window_size: 搜索窗口大小

        Returns:
            降噪后的图片
        """
        logger.debug("执行 NLM 降噪: h=%s（耗时较长）", h)
        return cv2.fastNlMeansDenoisingColored(
            image, None, h, h, template_window_size, search_window_size
        )

    @staticmethod
    def denoise_adaptive(image: np.ndarray, strength: int = 3) -> np.ndarray:
        """
        自适应降噪（根据图片质量自动选择算法）

        根据评估的图片噪声水平和指定的降噪强度，自动选择最合适的降噪算法。

        【噪声阈值与方差的关系】
        归一化公式：noise = variance / 500（见 estimate_noise_level）
        - noise < 0.02  → variance < 10   （几乎无噪点）
        - noise < 0.05  → variance < 25   （低噪声）
        - noise >= 0.05 → variance >= 25  （有明显噪声）

        Args:
            image: 输入图片
            strength: 降噪强度 1-10，数值越大降噪越强

        Returns:
            降噪后的图片
        """
        noise_level = ImagePreprocessor.estimate_noise_level(image)
        logger.info("图片噪声评估: %.3f", noise_level)

        if noise_level < 0.02:
            # 极低噪声：轻度双边滤波，几乎不改动细节
            return ImagePreprocessor.denoise_bilateral(
                image, d=5, sigma_color=50, sigma_space=50
            )

        if noise_level < 0.05:
            # 低噪声：按强度选择
            if strength <= 3:
                return ImagePreprocessor.denoise_bilateral(
                    image, d=9, sigma_color=75, sigma_space=75
                )
            return ImagePreprocessor.denoise_gaussian(image, (5, 5))

        # 明显噪声：强力降噪
        if strength <= 3:
            return ImagePreprocessor.denoise_median(image, 5)
        if strength <= 7:
            return ImagePreprocessor.denoise_gaussian(image, (7, 7))
        # 最强降噪：NLM（慢，但对文字场景效果好）
        return ImagePreprocessor.denoise_nlm(image, h=15)

    @staticmethod
    def estimate_noise_level(image: np.ndarray) -> float:
        """
        估计图片噪声水平

        使用拉普拉斯算子计算图像的二阶导数，通过方差评估噪声程度。

        【归一化策略】
        与 adaptive_preprocessor.py 保持一致：variance / 500（上限 1.0）。

        【局限性】
        文字本身就是高频信号，文字密集的清晰图片也会得到较大方差，
        可能被误判为"有噪声"。如需更精细的噪声评估，
        建议改用局部方差中位数或边缘保留度指标。

        Args:
            image: 输入图片

        Returns:
            噪声水平（0-1，越小噪声越低）
        """
        if len(image.shape) == 3:
            gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
        else:
            gray = image

        laplacian = cv2.Laplacian(gray, cv2.CV_64F)
        variance = laplacian.var()

        # 归一化：variance 500 对应 noise_level 1.0
        # 与 adaptive_preprocessor 保持一致，避免两套阈值互相冲突
        noise_level = min(1.0, variance / 500)
        return noise_level

    # ========================================================================
    # 图片增强模块
    # ========================================================================

    @staticmethod
    def sharpen(
        image: np.ndarray,
        strength: float = 1.0,
        normalize: bool = False
    ) -> np.ndarray:
        """
        图片锐化（增强文字边缘）

        通过拉普拉斯算子增强图像的高频信息，使文字边缘更清晰。

        【kernel 和不为 1 的问题】
        卷积核为 [[0,-1,0],[-1,4+s,-1],[0,-1,0]]，其和为 strength。
        - strength = 1.0：和为 1，亮度不变
        - strength = 1.5：和为 1.5，图片整体变亮
        - strength = 0.5：和为 0.5，图片整体变暗

        如果需要"锐化但保持亮度"，传 normalize=True。

        Args:
            image: 输入图片
            strength: 锐化强度（0-2，1 为标准）
            normalize: 是否归一化核（保持亮度）

        Returns:
            锐化后的图片
        """
        logger.debug("执行图片锐化: strength=%s, normalize=%s", strength, normalize)

        kernel = np.array([
            [0, -1, 0],
            [-1, 4 + strength, -1],
            [0, -1, 0],
        ], dtype=np.float32)

        if normalize:
            total = kernel.sum()
            if total != 0:
                kernel /= total

        return cv2.filter2D(image, -1, kernel)

    @staticmethod
    def adjust_contrast_brightness(
        image: np.ndarray,
        alpha: float = 1.2,
        beta: int = 10
    ) -> np.ndarray:
        """
        调整对比度和亮度

        公式：new_image = alpha * old_image + beta
        convertScaleAbs 会自动饱和到 0-255 范围。

        Args:
            image: 输入图片
            alpha: 对比度（1.0-2.0，>1 增强对比度）
            beta: 亮度（0-50，正值增加亮度）

        Returns:
            调整后的图片
        """
        logger.debug("调整对比度亮度: alpha=%s, beta=%s", alpha, beta)
        return cv2.convertScaleAbs(image, alpha=alpha, beta=beta)

    @staticmethod
    def histogram_equalization(image: np.ndarray) -> np.ndarray:
        """
        直方图均衡化（增强对比度）

        将图像直方图分布调整为均匀分布，增强对比度。

        【注意】
        对白底黑字的试卷，直方图均衡化可能让大片白色背景变灰，
        视觉上反而降低对比度。更推荐用 CLAHE（自适应直方图均衡化，
        见 adaptive_preprocessor.py 的 _apply_clahe）。

        Args:
            image: 输入图片

        Returns:
            增强后的图片
        """
        logger.debug("执行直方图均衡化")

        if len(image.shape) == 3:
            # 彩色图：在 YUV 空间只均衡亮度通道，保留色度
            yuv = cv2.cvtColor(image, cv2.COLOR_BGR2YUV)
            yuv[:, :, 0] = cv2.equalizeHist(yuv[:, :, 0])
            return cv2.cvtColor(yuv, cv2.COLOR_YUV2BGR)

        return cv2.equalizeHist(image)

    @staticmethod
    def adaptive_threshold(
        image: np.ndarray,
        block_size: int = 11,
        c: int = 2
    ) -> np.ndarray:
        """
        自适应阈值二值化（适合光照不均匀的图片）

        根据每个像素邻域内的像素值动态计算阈值，解决光照不均问题。

        Args:
            image: 输入图片
            block_size: 邻域大小（必须是 ≥3 的奇数）
            c: 从均值中减去的常数，用于微调阈值

        Returns:
            二值化后的图片（像素值仅为 0 或 255）
        """
        logger.debug("执行自适应二值化: block_size=%s, c=%s", block_size, c)

        # block_size 必须是奇数，OpenCV 对偶数会直接报错
        if block_size < 3:
            block_size = 3
        if block_size % 2 == 0:
            block_size += 1

        if len(image.shape) == 3:
            gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
        else:
            gray = image

        binary = cv2.adaptiveThreshold(
            gray, 255,
            cv2.ADAPTIVE_THRESH_GAUSSIAN_C,
            cv2.THRESH_BINARY,
            block_size, c,
        )

        # 保持输出三通道，与其他方法一致
        if len(image.shape) == 3:
            return cv2.cvtColor(binary, cv2.COLOR_GRAY2BGR)
        return binary

    @staticmethod
    def remove_light_shadow(image: np.ndarray) -> np.ndarray:
        """
        去除光影影响（适用于不均匀光照）

        通过估计背景光照并做归一化，消除阴影和光照不均的影响。

        【方法选择】
        使用标准光照归一化：`gray / background * 255`
        - 平坦区域（gray ≈ background）：结果 ≈ 255（白）
        - 文字区域（gray << background）：结果 << 255（深色）
        这样处理后背景保持白色，文字保留，适合 OCR 场景。

        ⚠️ 原实现 `gray - background + 128` 会让背景变成中灰（128），
        严重降低 OCR 可用的对比度。本版本已修正。

        Args:
            image: 输入图片

        Returns:
            处理后的图片
        """
        logger.debug("执行光影去除")

        if len(image.shape) == 3:
            gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
        else:
            gray = image

        # 大核高斯模糊：估计背景光照（保留低频）
        background = cv2.GaussianBlur(gray, (51, 51), 0)

        # 标准光照归一化：除以背景，把背景拉到 255
        # scale=255 表示 (gray / (background + ε)) * 255
        result = cv2.divide(gray, background, scale=255)
        result = np.clip(result, 0, 255).astype(np.uint8)

        if len(image.shape) == 3:
            return cv2.cvtColor(result, cv2.COLOR_GRAY2BGR)
        return result

    # ========================================================================
    # 切题处理模块
    # ========================================================================

    @staticmethod
    def detect_question_regions(
        image: np.ndarray,
        method: str = "contour"
    ) -> List[Tuple[int, int, int, int]]:
        """
        检测题目区域（按题目分割）

        【重要说明】
        本方法本质是"文本块切分"，**不依赖题号识别**。
        真正的"按题号 1、2、3 切分"请用 ocr_service._process_with_split
        （它先 OCR 识别题号，再按题号定位切分）。

        本方法的适用场景：
        - 没有 OCR 可用，只想把图片切成若干文本块
        - 作为 OCR 切题失败时的兜底

        Args:
            image: 输入图片
            method: contour（轮廓法，默认）/ projection（投影法）

        Returns:
            区域列表，每项为 (x, y, w, h)
        """
        logger.info("开始检测题目区域，方法: %s", method)

        if method == "projection":
            return ImagePreprocessor._detect_by_projection(image)

        if method != "contour":
            logger.warning("未知的检测方法: %s，回退到轮廓法", method)
        return ImagePreprocessor._detect_by_contour(image)

    @staticmethod
    def _detect_by_contour(image: np.ndarray) -> List[Tuple[int, int, int, int]]:
        """
        基于轮廓检测文本区域（内部方法）

        流程：灰度 → OTSU 二值化 → 形态学膨胀连接相邻文字 → 找轮廓 → 过滤小区域
        """
        if len(image.shape) == 3:
            gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
        else:
            gray = image

        # OTSU 自动阈值 + 反转（文字为白，背景为黑）
        _, binary = cv2.threshold(
            gray, 0, 255, cv2.THRESH_BINARY_INV + cv2.THRESH_OTSU
        )

        # 水平方向膨胀，连接同一行的文字块（如"1. 下列…"的"1"和"下列"）
        kernel = cv2.getStructuringElement(cv2.MORPH_RECT, (10, 3))
        dilated = cv2.dilate(binary, kernel, iterations=2)

        contours, _ = cv2.findContours(
            dilated, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE
        )

        # 最小高度：1% 图高，且不低于 20px，避免小题被误过滤
        min_height = max(20, int(image.shape[0] * 0.01))

        regions = []
        for contour in contours:
            x, y, w, h = cv2.boundingRect(contour)
            if h < min_height or w < 20:
                continue
            regions.append((x, y, w, h))

        regions.sort(key=lambda r: r[1])

        merged = ImagePreprocessor._merge_regions(regions, threshold=30)
        logger.info("轮廓法检测到 %d 个文本区域", len(merged))
        return merged

    @staticmethod
    def _detect_by_projection(image: np.ndarray) -> List[Tuple[int, int, int, int]]:
        """
        基于投影法检测文本区域（内部方法）

        流程：计算水平投影（每行文字像素数）→ 找到空白行作为分割点 → 分段
        """
        if len(image.shape) == 3:
            gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
        else:
            gray = image

        _, binary = cv2.threshold(
            gray, 0, 255, cv2.THRESH_BINARY_INV + cv2.THRESH_OTSU
        )

        # 每行的白色像素数（文字像素）
        horizontal_projection = np.sum(binary, axis=1) // 255

        height, width = image.shape[:2]
        # 阈值按图宽比例设置，避免小图/大图差异
        # - low：判定为"空白行"的上限
        # - high：判定为"内容行"的下限
        low_threshold = max(5, int(width * 0.005))
        high_threshold = max(50, int(width * 0.025))

        split_positions = []
        for i in range(1, height - 1):
            if horizontal_projection[i] < low_threshold:
                if (horizontal_projection[i - 1] > high_threshold
                        and horizontal_projection[i + 1] > high_threshold):
                    split_positions.append(i)

        # 按分割点构建区域
        regions = []
        start = 0
        for pos in split_positions:
            if pos - start > 50:
                regions.append((0, start, width, pos - start))
            start = pos
        if height - start > 50:
            regions.append((0, start, width, height - start))

        logger.info("投影法检测到 %d 个文本区域", len(regions))
        return regions

    @staticmethod
    def _merge_regions(
        regions: List[Tuple[int, int, int, int]],
        threshold: int = 30
    ) -> List[Tuple[int, int, int, int]]:
        """
        合并垂直相邻的区域

        合并逻辑使用**并集**而不是简单取宽度最大：
        - x = min(两块的 x)
        - x + w = max(两块的 x + w)
        这样合并后的区域能完整覆盖两块的空间范围。

        Args:
            regions: 区域列表，已按 y 坐标排序
            threshold: 合并阈值（像素），垂直间距小于此值时合并

        Returns:
            合并后的区域列表
        """
        if not regions:
            return []

        merged = []
        current = list(regions[0])

        for region in regions[1:]:
            gap = region[1] - (current[1] + current[3])
            if gap < threshold:
                # 并集：x 取最小，x+w 取最大，y 保持不变，y+h 取最大
                x_min = min(current[0], region[0])
                x_max = max(current[0] + current[2], region[0] + region[2])
                y_min = current[1]
                y_max = max(current[1] + current[3], region[1] + region[3])
                current = [x_min, y_min, x_max - x_min, y_max - y_min]
            else:
                merged.append(tuple(current))
                current = list(region)

        merged.append(tuple(current))
        return merged

    @staticmethod
    def split_by_questions(
        image: np.ndarray,
        min_question_height: int = 100,
        max_questions: int = 20
    ) -> List[np.ndarray]:
        """
        将长图按文本区域切分成多个子图

        【注意】
        这是一个"文本块切分"，不保证每个子图对应一道题。
        真正的按题号切分请用 ocr_service 的切题逻辑。

        【参数一致性提示】
        - `_detect_by_projection` 内部最小高度为 50px，
          如果本方法的 `min_question_height` 大于 50，
          投影法产生的 50-100px 区域会被过滤掉。
        - 默认值 100 是为了过滤掉页眉、装饰线等非正文区域。
          如果发现小题被误过滤，可以下调到 50。

        Args:
            image: 输入图片
            min_question_height: 每块最小高度
            max_questions: 最大切块数量

        Returns:
            切分后的图片列表
        """
        logger.info("开始切题处理")

        regions = ImagePreprocessor.detect_question_regions(image)

        if len(regions) > max_questions:
            logger.warning("检测到 %d 个区域，限制为 %d", len(regions), max_questions)
            regions = regions[:max_questions]

        sub_images = []
        padding = 20  # 上下左右各留 20px，避免切掉文字边缘

        for i, (x, y, w, h) in enumerate(regions):
            y_start = max(0, y - padding)
            y_end = min(image.shape[0], y + h + padding)
            x_start = max(0, x - padding)
            x_end = min(image.shape[1], x + w + padding)

            sub_img = image[y_start:y_end, x_start:x_end]

            if sub_img.shape[0] >= min_question_height:
                sub_images.append(sub_img)
                logger.debug("切出第 %d 块: %s", i + 1, sub_img.shape)

        logger.info("成功切出 %d 块文本区域", len(sub_images))
        return sub_images

    # ========================================================================
    # 综合预处理流程
    # ========================================================================

    @staticmethod
    def preprocess_pipeline(
        image: np.ndarray,
        denoise: bool = True,
        sharpen: bool = True,
        adjust_lighting: bool = True,
        remove_shadow: bool = True,
        auto_rotate: bool = True
    ) -> np.ndarray:
        """
        完整的预处理流程

        推荐顺序：
        1. 自动旋转纠正（先摆正，避免后续裁切歪斜）
        2. 去阴影（光照不均会干扰降噪判断）
        3. 降噪
        4. 调整对比度/亮度
        5. 锐化（最后一步，锐化前先降噪避免放大噪点）

        这个顺序在大多数试卷场景下效果稳定。
        如果你发现特定图片效果不佳，可以单独关掉某些步骤调试。

        Args:
            image: 输入图片
            denoise: 是否降噪
            sharpen: 是否锐化
            adjust_lighting: 是否调整光照
            remove_shadow: 是否去除阴影
            auto_rotate: 是否自动旋转纠正

        Returns:
            预处理后的图片
        """
        logger.info("开始预处理流程")
        result = image.copy()

        if auto_rotate:
            result = ImagePreprocessor.auto_rotate(result)

        if remove_shadow:
            result = ImagePreprocessor.remove_light_shadow(result)

        if denoise:
            result = ImagePreprocessor.denoise_adaptive(result, strength=5)

        if adjust_lighting:
            result = ImagePreprocessor.adjust_contrast_brightness(
                result, alpha=1.2, beta=10
            )
            result = ImagePreprocessor.histogram_equalization(result)

        if sharpen:
            # normalize=True：保亮度，避免锐化导致图片整体变亮
            result = ImagePreprocessor.sharpen(result, strength=1.2, normalize=True)

        logger.info("预处理流程完成")
        return result

    @staticmethod
    def auto_rotate(image: np.ndarray, max_angle: float = 15.0) -> np.ndarray:
        """
        自动旋转纠正（基于 Hough 变换检测直线角度）

        【算法说明】
        1. Canny 边缘检测
        2. HoughLinesP 检测直线段
        3. 收集所有直线的倾斜角（只保留 |angle| < max_angle 的）
        4. 取角度中位数作为图片倾斜角
        5. 旋转纠正

        【为什么不用 minAreaRect】
        原实现用 `np.where(gray > 0)` 检测像素点，但白底黑字图里
        几乎所有像素都 > 0，算出的矩形覆盖全图，角度几乎总是 0 或 90，
        等于没有效果。Hough 变换只关注"文字行形成的直线"，更可靠。

        Args:
            image: 输入图片
            max_angle: 只考虑此角度范围内的直线（默认 15°，避免误判横竖线）

        Returns:
            旋转后的图片（如果倾斜角度大于 0.5°）
        """
        logger.debug("执行自动旋转纠正")

        if len(image.shape) == 3:
            gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
        else:
            gray = image

        # Canny 边缘检测（参数为经验值，适配大部分试卷）
        edges = cv2.Canny(gray, 50, 150, apertureSize=3)

        # HoughLinesP 检测短线段
        lines = cv2.HoughLinesP(
            edges, 1, np.pi / 180, 100,
            minLineLength=100, maxLineGap=10,
        )

        if lines is None or len(lines) < 5:
            logger.debug("未检测到足够的直线，跳过旋转")
            return image

        # 收集接近水平的线（|angle| < max_angle）
        angles = []
        for line in lines:
            x1, y1, x2, y2 = line[0]
            if x2 == x1:
                continue
            angle = np.degrees(np.arctan2(y2 - y1, x2 - x1))
            if abs(angle) < max_angle:
                angles.append(angle)

        if not angles:
            return image

        median_angle = float(np.median(angles))
        if abs(median_angle) < 0.5:
            # 角度太小，旋转反而引入插值误差
            return image

        h, w = image.shape[:2]
        center = (w // 2, h // 2)
        M = cv2.getRotationMatrix2D(center, median_angle, 1.0)
        rotated = cv2.warpAffine(
            image, M, (w, h),
            flags=cv2.INTER_CUBIC,
            borderMode=cv2.BORDER_REPLICATE,
        )
        logger.info("图片旋转了 %.2f 度", median_angle)
        return rotated

    # ========================================================================
    # 工具函数
    # ========================================================================

    @staticmethod
    def resize_if_needed(
        image: np.ndarray,
        max_width: int = 2000,
        max_height: int = 3000
    ) -> np.ndarray:
        """
        如果图片太大，按比例缩放

        超过最大限制时等比例缩小，保持长宽比。
        """
        h, w = image.shape[:2]

        if w > max_width or h > max_height:
            ratio = min(max_width / w, max_height / h)
            new_w = int(w * ratio)
            new_h = int(h * ratio)

            # INTER_AREA 适合缩小，效果比 INTER_LINEAR 更平滑
            resized = cv2.resize(image, (new_w, new_h), interpolation=cv2.INTER_AREA)
            logger.info("图片缩放: %dx%d -> %dx%d", w, h, new_w, new_h)
            return resized

        return image

    @staticmethod
    def save_image(image: np.ndarray, output_path: str):
        """
        保存图片到文件

        自动创建父目录（如果不存在）。
        """
        Path(output_path).parent.mkdir(parents=True, exist_ok=True)
        cv2.imwrite(output_path, image)
        logger.info("图片已保存: %s", output_path)


# ============================================================================
# 便捷函数
# ============================================================================

def preprocess_image(image_path: str, output_path: Optional[str] = None) -> np.ndarray:
    """
    预处理单张图片的便捷函数

    Args:
        image_path: 输入图片路径
        output_path: 输出路径（可选）

    Returns:
        预处理后的图片数组

    Raises:
        ValueError: 图片无法读取
    """
    image = cv2.imread(image_path)
    if image is None:
        raise ValueError("无法读取图片: %s" % image_path)

    processor = ImagePreprocessor()
    processed = processor.preprocess_pipeline(image)

    if output_path:
        processor.save_image(processed, output_path)

    return processed


def split_questions(image_path: str, output_dir: str) -> List[str]:
    """
    切分文本区域并保存

    流程：读取 → 预处理 → 切分 → 保存子图

    Args:
        image_path: 输入图片路径
        output_dir: 输出目录

    Returns:
        子图文件路径列表

    Raises:
        ValueError: 图片无法读取
    """
    image = cv2.imread(image_path)
    if image is None:
        raise ValueError("无法读取图片: %s" % image_path)

    processor = ImagePreprocessor()
    processed = processor.preprocess_pipeline(image)
    sub_images = processor.split_by_questions(processed)

    output_paths = []
    for i, sub_img in enumerate(sub_images):
        path = Path(output_dir) / f"question_{i + 1:03d}.jpg"
        processor.save_image(sub_img, str(path))
        output_paths.append(str(path))

    logger.info("切题完成，共 %d 个文件", len(output_paths))
    return output_paths