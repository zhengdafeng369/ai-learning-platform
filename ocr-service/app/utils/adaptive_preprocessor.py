# pylint: skip-file
# ↑ 项目统一：跳过静态检查

"""
自适应图片预处理器模块
====================
根据图片质量（噪声水平）自动调整预处理策略，避免"一刀切"导致的：
- 低噪声图片：降噪过度，文字变模糊
- 高噪声图片：降噪不足，噪点残留

【核心策略】
1. 评估图片噪声水平（拉普拉斯方差法）
2. 根据噪声水平选择对应处理强度
3. 最后统一做适度锐化

【使用方式】
    from app.utils.adaptive_preprocessor import AdaptiveImagePreprocessor

    preprocessor = AdaptiveImagePreprocessor()
    result = preprocessor.preprocess(image)

【⚠️ 算法局限（重要）】
拉普拉斯方差法本质是衡量"图片中的高频能量"。文字本身就是高频信号，
因此**文字密集的清晰图片**也会得到较大的方差，可能被误判为"高噪声"，
进而被强降噪 + 二值化，反而导致文字变糊。

如果实际使用中发现密集文字试卷被过度处理，可以考虑以下改进方向：
- 改用"局部方差的中位数"而非全局方差
- 或用"边缘保留度"（如双边滤波前后差异）作为噪声指标
- 或对文字密集场景直接跳过强降噪档

当前版本保留原始行为，仅在注释中标注局限。
"""

# ============================================================
# 标准库导入
# ============================================================
from typing import Optional, Tuple

# ============================================================
# 第三方库导入
# ============================================================
import cv2
import numpy as np

# ============================================================
# 项目内部导入
# ============================================================
from app.core.logger import logger


class AdaptiveImagePreprocessor:
    """
    自适应图片预处理器

    【噪声等级划分】
    - 低噪声 (< 0.3):  图片质量优秀，几乎不处理
    - 中噪声 (0.3-0.5): 图片质量良好，轻度降噪
    - 较高噪声 (0.5-0.7): 图片有噪点，中度降噪 + 光照校正
    - 高噪声 (> 0.7):   图片质量差，强降噪 + 全面增强

    【阈值与方差的对应关系】
    noise = variance / 500（上限 1.0），因此：
    - 阈值 0.3 → variance 150
    - 阈值 0.5 → variance 250
    - 阈值 0.7 → variance 350
    """

    # ================================================================
    # 噪声阈值配置（可根据实际效果调整）
    # ================================================================
    NOISE_THRESHOLD_LOW = 0.3      # 低噪声阈值
    NOISE_THRESHOLD_MEDIUM = 0.5   # 中等噪声阈值
    NOISE_THRESHOLD_HIGH = 0.7     # 高噪声阈值

    # ================================================================
    # 主入口
    # ================================================================
    @staticmethod
    def preprocess(image: np.ndarray) -> np.ndarray:
        """
        自适应预处理流水线

        【处理流程】
        1. 转灰度图
        2. 评估噪声水平
        3. 根据噪声水平选择处理策略
        4. 适度锐化
        5. 转回 BGR 格式

        Args:
            image: 原始图片 (BGR格式，numpy数组)

        Returns:
            np.ndarray: 预处理后的图片 (BGR格式)

        Raises:
            ValueError: image 为 None 或不是有效数组
        """
        # ----------------------------------------------------------
        # 前置校验：None 或空图直接报错，避免 cvtColor 抛难懂的异常
        # ----------------------------------------------------------
        if image is None:
            raise ValueError("输入图片为 None，无法预处理")
        if not isinstance(image, np.ndarray) or image.size == 0:
            raise ValueError("输入图片不是有效的 numpy 数组")

        # ----------------------------------------------------------
        # 步骤1：灰度化
        # ----------------------------------------------------------
        # 如果输入已经是单通道灰度图，直接复用；否则转灰度
        if len(image.shape) == 2:
            gray = image
        else:
            gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)

        # 降为 debug：批量处理时避免刷屏
        logger.debug("图片尺寸: %dx%d 像素", gray.shape[1], gray.shape[0])

        # ----------------------------------------------------------
        # 步骤2：评估噪声水平
        # ----------------------------------------------------------
        noise_level = AdaptiveImagePreprocessor._estimate_noise(gray)
        logger.info("图片噪声评估: %.3f", noise_level)

        # ----------------------------------------------------------
        # 步骤3：根据噪声水平选择处理策略
        # 注意：不再保留 apply_clahe 变量（原代码里赋值后从未使用）
        # ----------------------------------------------------------
        if noise_level < AdaptiveImagePreprocessor.NOISE_THRESHOLD_LOW:
            # ============================================
            # 低噪声：图片质量好，几乎不需要处理
            # ============================================
            logger.info("📷 图片质量优秀 (噪声: %.3f)，跳过降噪，仅轻度锐化", noise_level)
            denoised = gray
            sharpen_strength = 0.3

        elif noise_level < AdaptiveImagePreprocessor.NOISE_THRESHOLD_MEDIUM:
            # ============================================
            # 中等噪声：轻度降噪
            # ============================================
            logger.info("📷 图片质量良好 (噪声: %.3f)，轻度降噪", noise_level)
            denoised = AdaptiveImagePreprocessor._bilateral_filter(
                gray, d=5, sigma_color=30, sigma_space=30
            )
            sharpen_strength = 0.5

        elif noise_level < AdaptiveImagePreprocessor.NOISE_THRESHOLD_HIGH:
            # ============================================
            # 较高噪声：中度降噪 + CLAHE 光照校正
            # ============================================
            logger.info("📷 图片有噪声 (噪声: %.3f)，中度降噪 + 光照校正", noise_level)
            denoised = AdaptiveImagePreprocessor._bilateral_filter(
                gray, d=7, sigma_color=50, sigma_space=50
            )
            denoised = AdaptiveImagePreprocessor._apply_clahe(denoised, clip_limit=2.0)
            sharpen_strength = 1.0

        else:
            # ============================================
            # 高噪声：强降噪 + 全面增强
            # ============================================
            logger.info("📷 图片质量较差 (噪声: %.3f)，强降噪 + 全面增强", noise_level)
            denoised = AdaptiveImagePreprocessor._bilateral_filter(
                gray, d=9, sigma_color=75, sigma_space=75
            )
            denoised = AdaptiveImagePreprocessor._apply_clahe(denoised, clip_limit=3.0)
            # 对极差图片增加自适应阈值增强
            denoised = AdaptiveImagePreprocessor._adaptive_threshold_enhance(denoised)
            sharpen_strength = 1.5

        # ----------------------------------------------------------
        # 步骤4：USM 锐化
        # ----------------------------------------------------------
        if sharpen_strength > 0:
            denoised = AdaptiveImagePreprocessor._unsharp_mask(
                denoised, strength=sharpen_strength
            )
            logger.info("🔪 应用锐化: 强度 %.1f", sharpen_strength)

        # ----------------------------------------------------------
        # 步骤5：转回 BGR 格式
        # 说明：输出三通道灰度图，下游若需要彩色信息，不应走这条链路
        # ----------------------------------------------------------
        result = cv2.cvtColor(denoised, cv2.COLOR_GRAY2BGR)

        # ----------------------------------------------------------
        # 步骤6：评估处理效果
        # ----------------------------------------------------------
        final_noise = AdaptiveImagePreprocessor._estimate_noise(denoised)
        reduction = (1 - final_noise / noise_level) * 100 if noise_level > 0 else 0.0
        logger.info(
            "✅ 处理完成: 噪声 %.3f → %.3f (降噪 %.1f%%)",
            noise_level, final_noise, reduction
        )

        return result

    # ================================================================
    # 噪声评估
    # ================================================================
    @staticmethod
    def _estimate_noise(gray_image: np.ndarray) -> float:
        """
        评估图片噪声水平

        【原理】
        使用拉普拉斯变换检测图片中的高频信息。
        方差越大 → 高频信息越多 → 噪声或纹理越强。

        【归一化策略】
        使用经验阈值 500 作为上限：
        - variance < 150  → noise < 0.3 (低噪声)
        - variance ≈ 250  → noise ≈ 0.5 (中等噪声)
        - variance > 350  → noise > 0.7 (高噪声)

        【⚠️ 已知局限】
        文字本身就是高频信号，密集文字的清晰图片方差也可能偏高（300+），
        会被误判为"较高噪声"甚至"高噪声"。详见模块头部说明。

        Args:
            gray_image: 灰度图

        Returns:
            float: 噪声水平 (0.0 ~ 1.0)
        """
        laplacian = cv2.Laplacian(gray_image, cv2.CV_64F)
        variance = laplacian.var()
        # 用 500 作为经验上限，限制到 0~1 区间
        noise = min(variance / 500.0, 1.0)
        return round(noise, 3)

    # ================================================================
    # 降噪方法
    # ================================================================
    @staticmethod
    def _bilateral_filter(
        gray: np.ndarray,
        d: int = 5,
        sigma_color: float = 30,
        sigma_space: float = 30
    ) -> np.ndarray:
        """
        双边滤波降噪

        【原理】
        同时考虑空间距离和像素值差异：
        - 空间距离近 + 颜色相近 → 保留（边缘清晰）
        - 空间距离远 + 颜色差异大 → 平滑（去噪）

        【为什么选双边滤波而不是高斯滤波】
        高斯滤波只考虑空间距离，会把文字边缘也模糊掉。
        双边滤波能保持边缘清晰，更适合文字场景。

        【参数说明】
        - d: 滤波核直径，越大降噪越强，但计算越慢
        - sigma_color: 颜色空间标准差，越大越能平滑颜色差异大的区域
        - sigma_space: 坐标空间标准差，越大越能平滑距离远的区域

        Args:
            gray: 灰度图
            d: 滤波核直径
            sigma_color: 颜色标准差
            sigma_space: 空间标准差

        Returns:
            np.ndarray: 降噪后的灰度图
        """
        return cv2.bilateralFilter(gray, d, sigma_color, sigma_space)

    # ================================================================
    # 光照校正
    # ================================================================
    @staticmethod
    def _apply_clahe(
        gray: np.ndarray,
        clip_limit: float = 2.0,
        tile_grid_size: Tuple[int, int] = (8, 8)
    ) -> np.ndarray:
        """
        CLAHE (Contrast Limited Adaptive Histogram Equalization)
        自适应直方图均衡化

        【原理】
        将图片分成多个小块，每个小块独立做直方图均衡化，
        然后拼接起来，同时限制对比度防止噪声放大。

        【适用场景】
        - 光照不均的试卷（如左边暗、右边亮）
        - 拍照时有阴影的图片

        【参数说明】
        - clip_limit: 对比度限制阈值，越大对比度越强
          推荐值：1.5 ~ 3.0
        - tile_grid_size: 网格大小，越小越精细
          推荐值：(8, 8)

        Args:
            gray: 灰度图
            clip_limit: 对比度限制
            tile_grid_size: 网格大小

        Returns:
            np.ndarray: 校正后的灰度图
        """
        clahe = cv2.createCLAHE(
            clipLimit=clip_limit,
            tileGridSize=tile_grid_size
        )
        return clahe.apply(gray)

    # ================================================================
    # 锐化方法
    # ================================================================
    @staticmethod
    def _unsharp_mask(
        gray: np.ndarray,
        strength: float = 1.0,
        blur_radius: int = 3
    ) -> np.ndarray:
        """
        USM (Unsharp Mask) 锐化

        【原理】
        1. 对原图做高斯模糊，得到"模糊版"（低频信息）
        2. 原图 - 模糊版 = 高频信息（边缘、细节）
        3. 原图 + strength × 高频 = 锐化结果

        【为什么选 USM 而不是其他锐化方法】
        USM 是 Photoshop 等专业软件使用的锐化算法，
        效果自然，不会产生明显的白边。

        【参数说明】
        - strength: 锐化强度 (0.0 ~ 2.0)
          0.5: 轻微锐化
          1.0: 标准锐化
          1.5: 强锐化
        - blur_radius: 模糊半径，越大锐化范围越大

        Args:
            gray: 灰度图
            strength: 锐化强度
            blur_radius: 高斯模糊半径

        Returns:
            np.ndarray: 锐化后的灰度图
        """
        # 生成模糊版（blur_radius=0 时由 sigma 自动推导核大小）
        blurred = cv2.GaussianBlur(gray, (0, 0), blur_radius)

        # 原图 + strength × (原图 - 模糊版)
        # 等价于 gray * (1 + strength) + blurred * (-strength)
        sharpened = cv2.addWeighted(
            gray,            # 原图权重系数见下
            1.0 + strength,  # 原图放大
            blurred,         # 模糊图
            -strength,       # 减去模糊（负权重）
            0                # 偏移
        )

        # cv2.addWeighted 对 uint8 已做饱和截断，
        # 这里的 clip + astype 属于冗余保险，保留以防类型推断问题
        return np.clip(sharpened, 0, 255).astype(np.uint8)

    # ================================================================
    # 极端情况增强
    # ================================================================
    @staticmethod
    def _adaptive_threshold_enhance(
        gray: np.ndarray,
        block_size: int = 15,
        c: int = 2,
        blend_ratio: float = 0.3
    ) -> np.ndarray:
        """
        自适应阈值增强

        【原理】
        对图片做自适应二值化（黑白的极端版本），
        然后与原图混合，让文字更突出。

        【适用场景】
        图片质量极差（噪声 > 0.7），噪点多、文字淡的情况。

        【注意】
        此方法会损失一些灰度细节，
        只建议在极端情况下使用。

        Args:
            gray: 灰度图
            block_size: 局部区域大小（OpenCV 要求必须是 >=3 的奇数，本方法会自动修正）
            c: 阈值偏移，越大文字越细
            blend_ratio: 二值化结果混合比例 (0.0 ~ 1.0)
                         0.3 = 30% 二值化 + 70% 原图

        Returns:
            np.ndarray: 增强后的灰度图
        """
        # OpenCV 要求 block_size 是 >=3 的奇数，传偶数会抛错，这里自动修正
        if block_size < 3:
            block_size = 3
        if block_size % 2 == 0:
            block_size += 1

        # 自适应阈值二值化
        binary = cv2.adaptiveThreshold(
            gray,
            255,                              # 最大值
            cv2.ADAPTIVE_THRESH_GAUSSIAN_C,   # 高斯加权
            cv2.THRESH_BINARY,
            block_size,
            c
        )

        # 与原图混合，保留部分灰度信息
        enhanced = cv2.addWeighted(gray, 1 - blend_ratio, binary, blend_ratio, 0)
        return enhanced


# ============================================================================
# 便捷函数
# ============================================================================

def preprocess_image_adaptive(
    image_path: str,
    output_path: Optional[str] = None
) -> np.ndarray:
    """
    对单张图片进行自适应预处理（便捷函数）

    【使用示例】
        result = preprocess_image_adaptive("input.jpg", "output.jpg")

    Args:
        image_path: 输入图片路径
        output_path: 输出保存路径（可选）

    Returns:
        np.ndarray: 预处理后的图片数组 (BGR格式)

    Raises:
        ValueError: 图片无法读取
    """
    image = cv2.imread(image_path)
    if image is None:
        raise ValueError("无法读取图片: %s" % image_path)

    logger.info("=" * 50)
    logger.info("开始自适应预处理: %s", image_path)
    logger.info("=" * 50)

    result = AdaptiveImagePreprocessor.preprocess(image)

    if output_path:
        cv2.imwrite(output_path, result)
        logger.info("预处理结果已保存: %s", output_path)

    return result