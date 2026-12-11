# pylint: skip-file
# ↑ 项目统一：跳过静态检查

"""
专业试卷预处理与切题模块
========================
基于试卷文档特性的专业处理方案，而非通用图片处理。

【设计理念】
试卷图片有固定的格式特征（题号模式、题型标题、留白分隔），
利用这些特征可以比通用图片处理更精准地切分题目。

【核心原理】
1. 质量评估：使用拉普拉斯方差 + 对比度双重评估，专为文字图片优化
2. 自适应降噪：根据图片质量分为 4 个等级，不过度处理
3. 题号切题：基于正则匹配题号模式，精准定位每道题
4. 版面切题：基于水平投影找到题目间空白区域，作为兜底方案

【使用方式】
    from app.utils.paper_processor import PaperProcessor, preprocess_paper

    result = preprocess_paper("试卷.jpg")
    processed_path = result['processed_path']

    image = cv2.imread("试卷.jpg")
    quality = PaperProcessor.assess_quality(image)
    if not quality['needs_processing']:
        print("图片质量优秀，无需处理")
"""

# ============================================================
# 标准库导入
# ============================================================
import re
from pathlib import Path
from typing import Any, Dict, List

# ============================================================
# 第三方库导入
# ============================================================
import cv2
import numpy as np

# ============================================================
# 项目内部导入
# ============================================================
from app.core.config import config
from app.core.logger import logger


class PaperProcessor:
    """
    专业试卷处理器

    【功能概述】
    专为试卷图片设计的处理流程，充分利用试卷的格式特征：
    - 题号模式：1. 1、 (1) ① 等
    - 题型标题：选择题、填空题、解答题等
    - 版面结构：题目间的空白分隔区域

    【适用场景】
    - 中小学试卷（含选择题、填空题、解答题）
    - 中高考真题
    - 课后练习题单

    【不适用场景】
    - 纯图片试卷（无文字题号）
    - 手写试卷（题号不规范）
    - 杂志/报纸（非试卷格式）
    """

    # ================================================================
    # 题号检测模式
    # ================================================================
    # 每个模式是 (正则表达式, 类型标识) 元组
    # 注意：'big'（题型标题）不在这个列表里——它在 split_questions_by_pattern
    # 里用专门的 type_match 处理，不参与题号扫描。
    QUESTION_PATTERNS = [
        # 数字题号：1.  1、  (1)  1)
        # 关键：`.` 后加负向前瞻 `(?!\d)`，避免把 "1.5 kg" 误切成题号 "1"
        # `(?:[、\)）]|\.(?!\d))` 表示：顿号/右括号 直接匹配；句点要求后面不是数字
        (r'(?:^|\n)\s*(\d+)(?:[、\)）]|\.(?!\d))\s*', 'number'),

        # 括号题号：(1)  （1）
        # 匹配被括号包围的数字
        (r'(?:^|\n)\s*[\(（](\d+)[\)）]\s*', 'bracket'),

        # 圈号题号：①②③④⑤⑥⑦⑧⑨⑩
        # 匹配 Unicode 圈号数字
        (r'(?:^|\n)\s*([①②③④⑤⑥⑦⑧⑨⑩])', 'circle'),
    ]

    # ================================================================
    # 噪声评估阈值（针对文字图片优化）
    # ================================================================
    # 拉普拉斯方差反映图片中的高频信息（边缘、纹理）
    # 对于文字图片：
    #   - 方差 > 800：文字清晰，边缘锐利
    #   - 方差 500-800：文字可辨，略有模糊
    #   - 方差 200-500：文字模糊，可能有噪点
    #   - 方差 < 200：严重模糊或噪点过多
    NOISE_THRESHOLDS = {
        'clean': 800,
        'acceptable': 500,
        'noisy': 200,
    }

    # ================================================================
    # 质量评估
    # ================================================================
    @staticmethod
    def assess_quality(image: np.ndarray) -> Dict[str, Any]:
        """
        综合评估图片质量

        【评估维度】
        1. 清晰度（Sharpness）：拉普拉斯方差，检测边缘锐度
        2. 对比度（Contrast）：像素标准差，检测明暗差异
        3. 噪声水平（Noise Level）：综合清晰度归一化计算

        【处理等级划分】
        - 'none'：质量优秀，完全不需要处理
        - 'light_sharpen'：质量良好，仅做轻度锐化
        - 'medium'：质量一般，降噪 + 增强对比度 + 锐化
        - 'heavy'：质量差，强降噪 + 全面增强

        Args:
            image: 原始图片（BGR 格式，numpy 数组）

        Returns:
            {
                'sharpness': float,       # 清晰度评分（0.0 ~ 1.0）
                'contrast': float,        # 对比度评分（0.0 ~ 1.0）
                'noise_level': float,     # 噪声等级（0.0 ~ 1.0，越高越差）
                'quality': str,           # excellent/good/acceptable/poor
                'needs_processing': bool,
                'processing_level': str,  # none/light_sharpen/medium/heavy
            }
        """
        # 灰度化：拉普拉斯和标准差都只需要亮度信息
        if len(image.shape) == 3:
            gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
        else:
            gray = image

        # ----------------------------------------------------------
        # 1. 清晰度评估（拉普拉斯方差法）
        # ----------------------------------------------------------
        # 方差越大 → 边缘越多/越锐利 → 图片越清晰
        laplacian = cv2.Laplacian(gray, cv2.CV_64F)
        sharpness = laplacian.var()

        # ----------------------------------------------------------
        # 2. 对比度评估（标准差法）
        # ----------------------------------------------------------
        # 标准差越大 → 明暗差异越大 → 对比度越高
        contrast = gray.std()
        # 归一化：文字图片对比度通常 > 40，80 以上视为满档
        contrast_score = min(contrast / 80.0, 1.0)

        # ----------------------------------------------------------
        # 3. 噪声评估（分段线性映射，必须保证区间连续）
        # ----------------------------------------------------------
        # 映射关系（noise_level 随 sharpness 单调递减）：
        #   sharpness = 800  → 0.0
        #   sharpness = 500  → 0.5   ← 相邻区间在此对齐
        #   sharpness = 200  → 0.9
        #   sharpness = 0    → 1.0
        if sharpness >= PaperProcessor.NOISE_THRESHOLDS['clean']:
            # [800, +∞) → noise ∈ [0, 0]
            noise_level = 0.0
            quality = 'excellent'
        elif sharpness >= PaperProcessor.NOISE_THRESHOLDS['acceptable']:
            # [500, 800) → noise ∈ [0, 0.5]
            # 原实现漏乘 0.5，导致 sharpness=500 时算出 1.0 与下一段 0.5 跳变
            noise_level = 0.5 * (
                PaperProcessor.NOISE_THRESHOLDS['clean'] - sharpness
            ) / (
                PaperProcessor.NOISE_THRESHOLDS['clean']
                - PaperProcessor.NOISE_THRESHOLDS['acceptable']
            )
            quality = 'good'
        elif sharpness >= PaperProcessor.NOISE_THRESHOLDS['noisy']:
            # [200, 500) → noise ∈ [0.5, 0.9]
            noise_level = 0.5 + 0.4 * (
                PaperProcessor.NOISE_THRESHOLDS['acceptable'] - sharpness
            ) / (
                PaperProcessor.NOISE_THRESHOLDS['acceptable']
                - PaperProcessor.NOISE_THRESHOLDS['noisy']
            )
            quality = 'acceptable'
        else:
            # [0, 200) → noise ∈ [0.9, 1.0]
            # 用 min(..., 0.1) 封顶，避免 sharpness 极低时 noise_level > 1.0
            noise_level = 0.9 + min(
                (PaperProcessor.NOISE_THRESHOLDS['noisy'] - sharpness) / 500, 0.1
            )
            quality = 'poor'

        # ----------------------------------------------------------
        # 4. 决定处理策略
        # ----------------------------------------------------------
        if quality == 'excellent':
            needs_processing = False
            processing_level = 'none'
        elif quality == 'good':
            needs_processing = False
            processing_level = 'light_sharpen'
        elif quality == 'acceptable':
            needs_processing = True
            processing_level = 'medium'
        else:
            needs_processing = True
            processing_level = 'heavy'

        result = {
            'sharpness': round(min(sharpness / 2000.0, 1.0), 3),
            'contrast': round(contrast_score, 3),
            'noise_level': round(noise_level, 3),
            'quality': quality,
            'needs_processing': needs_processing,
            'processing_level': processing_level,
        }

        logger.info(
            "图片质量评估: 清晰度=%.1f, 对比度=%.2f, 质量=%s, 需处理=%s, 处理等级=%s",
            sharpness, contrast_score, quality, needs_processing, processing_level
        )

        return result

    # ================================================================
    # 自适应预处理
    # ================================================================
    @staticmethod
    def preprocess(
        image: np.ndarray,
        quality_info: Dict[str, Any] = None
    ) -> np.ndarray:
        """
        根据质量评估结果进行自适应预处理

        【处理等级说明】
        - none：完全跳过处理
        - light_sharpen：仅 USM 锐化（strength 0.3）
        - medium：双边滤波降噪 + CLAHE 对比度增强 + 锐化（0.5）
        - heavy：强双边滤波 + 强 CLAHE + 强锐化（0.8）

        【为什么用双边滤波而非高斯滤波】
        双边滤波降噪时能保持边缘清晰，
        对文字图片来说，边缘清晰度比噪点去除更重要。

        【关于 USM 权重】
        cv2.addWeighted(gray, 1+s, blurred, -s, 0)：
        - 权重和为 1.0，处理前后整体亮度不变
        - s 越大锐化越强，但过大（>1.0）会产生白边

        Args:
            image: 原始图片（BGR 格式）
            quality_info: 质量评估结果（可选，不传则自动评估）

        Returns:
            np.ndarray: 预处理后的图片（BGR 格式）
        """
        if quality_info is None:
            quality_info = PaperProcessor.assess_quality(image)

        level = quality_info['processing_level']
        has_color = len(image.shape) == 3

        # 处理在灰度空间进行（OCR 不需要颜色，灰度更快且更稳定）
        gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY) if has_color else image

        # ============================================================
        # 等级 0：不处理
        # ============================================================
        if level == 'none':
            logger.info("图片质量优秀，跳过所有处理")
            result = gray

        # ============================================================
        # 等级 1：仅轻度锐化
        # ============================================================
        elif level == 'light_sharpen':
            logger.info("图片质量良好，仅做轻度锐化")
            blurred = cv2.GaussianBlur(gray, (0, 0), 1.5)
            # USM：原图 * 1.3 - 模糊 * 0.3，权重和 = 1.0
            result = cv2.addWeighted(gray, 1.3, blurred, -0.3, 0)
            result = np.clip(result, 0, 255).astype(np.uint8)

        # ============================================================
        # 等级 2：中度处理
        # ============================================================
        elif level == 'medium':
            logger.info("图片质量一般，适度降噪 + 增强对比度 + 锐化")
            # 双边滤波降噪
            denoised = cv2.bilateralFilter(gray, 5, 30, 30)

            # CLAHE 自适应直方图均衡化（限制对比度，防止噪点被放大）
            clahe = cv2.createCLAHE(clipLimit=1.5, tileGridSize=(8, 8))
            enhanced = clahe.apply(denoised)

            # USM 锐化
            blurred = cv2.GaussianBlur(enhanced, (0, 0), 2)
            result = cv2.addWeighted(enhanced, 1.5, blurred, -0.5, 0)
            result = np.clip(result, 0, 255).astype(np.uint8)

        # ============================================================
        # 等级 3：重度处理
        # ============================================================
        else:  # heavy
            logger.info("图片质量较差，全面增强处理")
            denoised = cv2.bilateralFilter(gray, 7, 50, 50)
            clahe = cv2.createCLAHE(clipLimit=2.5, tileGridSize=(8, 8))
            enhanced = clahe.apply(denoised)

            blurred = cv2.GaussianBlur(enhanced, (0, 0), 2.5)
            result = cv2.addWeighted(enhanced, 1.8, blurred, -0.8, 0)
            result = np.clip(result, 0, 255).astype(np.uint8)

        # 恢复三通道（如果输入是彩色图，保持格式一致）
        return cv2.cvtColor(result, cv2.COLOR_GRAY2BGR) if has_color else result

    # ================================================================
    # 基于题号模式的文本切题
    # ================================================================
    @staticmethod
    def split_questions_by_pattern(text: str) -> List[Dict[str, Any]]:
        """
        基于题号模式切分题目（纯文本方式）

        【工作原理】
        1. 扫描每一行，检测题型标题（行首的"选择题"等）
        2. 继续扫描，检测题号模式（1. 2. (1) ① 等）
        3. 将相邻题号之间的内容归为一道题目

        【与 ocr_service._process_with_split 的区别】
        - 本方法基于**文本行**切分，只适合"OCR 结果已经是规范文本"的场景
        - ocr_service 的切分基于**图片坐标**裁剪 + 二次 OCR，更精准

        Args:
            text: OCR 识别的完整文本（多行，用 \\n 分隔）

        Returns:
            [{'number': int, 'type': str, 'content': str}, ...]
        """
        questions: List[Dict[str, Any]] = []
        lines = text.split('\n')

        question_starts = []
        current_type = '未知'

        # 题型标题正则：行首匹配，可选带中文数字+分隔符
        # 举例：
        #   "一、选择题（每题3分）"  → 匹配，"选择题"
        #   "选择题"                  → 匹配
        #   "以下关于选择题的说法"    → 不匹配（行首不是"一、"/分隔符）
        type_pattern = re.compile(
            r'^\s*(?:[一二三四五六七八九十]+\s*[、，.]?\s*)?'
            r'(选择题|填空题|解答题|计算题|证明题|应用题|综合题)'
        )

        for i, raw_line in enumerate(lines):
            line = raw_line.strip()
            if not line:
                continue

            # ----------------------------------------------------------
            # 1. 优先匹配题型标题
            # ----------------------------------------------------------
            type_match = type_pattern.match(line)
            if type_match:
                current_type = type_match.group(1)
                # 题型标题行本身不属于任何题目，跳过
                continue

            # ----------------------------------------------------------
            # 2. 匹配题号
            # ----------------------------------------------------------
            for pattern, ptype in PaperProcessor.QUESTION_PATTERNS:
                match = re.match(pattern, line)
                if not match:
                    continue

                try:
                    if ptype == 'circle':
                        circle_map = '①②③④⑤⑥⑦⑧⑨⑩'
                        qnum = circle_map.index(match.group(1)) + 1
                    else:
                        qnum = int(match.group(1))

                    question_starts.append({
                        'line_index': i,
                        'number': qnum,
                        'type': current_type,
                    })
                except (ValueError, IndexError) as e:
                    logger.debug("题号解析失败（%s）：%s", ptype, e)

                # 一行只匹配一种模式，命中后立即跳出
                break

        # 根据题号位置切分内容
        for idx, start in enumerate(question_starts):
            start_line = start['line_index']
            end_line = (
                question_starts[idx + 1]['line_index']
                if idx + 1 < len(question_starts)
                else len(lines)
            )
            content = '\n'.join(lines[start_line:end_line]).strip()
            questions.append({
                'number': start['number'],
                'type': start['type'],
                'content': content,
            })

        logger.info("基于题号模式切题完成，共 %d 道题目", len(questions))
        return questions

    # ================================================================
    # 基于版面布局的图片切题
    # ================================================================
    @staticmethod
    def split_questions_by_layout(image: np.ndarray) -> List[np.ndarray]:
        """
        基于版面布局切分题目区域（图片方式）

        【工作原理】
        1. 二值化（黑白）
        2. 水平投影（统计每行的文字像素数）
        3. 找到连续多行的空白区域
        4. 空白区域作为分隔线，裁剪出每道题的区域

        【适用场景】
        - 图片清晰、题目间有明显空白分隔
        - 作为"题号模式失败"时的兜底方案

        【不适用场景】
        - 题目紧密排列无空白
        - 图片有严重倾斜
        - 多列排版的试卷

        Args:
            image: 试卷图片（BGR 或灰度图）

        Returns:
            裁剪后的题目区域图片列表
        """
        if len(image.shape) == 3:
            gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
        else:
            gray = image
        h, w = gray.shape

        # ----------------------------------------------------------
        # 1. 二值化（THRESH_BINARY_INV 让文字变白，便于统计）
        # ----------------------------------------------------------
        _, binary = cv2.threshold(
            gray, 0, 255, cv2.THRESH_BINARY_INV + cv2.THRESH_OTSU
        )

        # ----------------------------------------------------------
        # 2. 水平投影
        # ----------------------------------------------------------
        horizontal_projection = np.sum(binary, axis=1)

        # ----------------------------------------------------------
        # 3. 判定空白行
        # ----------------------------------------------------------
        # 阈值 = 平均值 × 0.1，加下限 5 防止极窄图/纯色图上阈值过小
        line_gap_threshold = max(np.mean(horizontal_projection) * 0.1, 5)
        blank_rows = horizontal_projection < line_gap_threshold

        # ----------------------------------------------------------
        # 4. 找连续多行的空白区域
        # ----------------------------------------------------------
        min_gap = int(h * 0.02)  # 至少 2% 页面高度才算题目分隔
        gaps = []
        gap_start = None
        for i, is_blank in enumerate(blank_rows):
            if is_blank and gap_start is None:
                gap_start = i
            elif not is_blank and gap_start is not None:
                if i - gap_start >= min_gap:
                    gaps.append((gap_start, i))
                gap_start = None
        # 如果图片底部就是空白，补一个"直到末尾"的 gap
        if gap_start is not None and h - gap_start >= min_gap:
            gaps.append((gap_start, h))

        # ----------------------------------------------------------
        # 5. 按分隔点裁剪
        # ----------------------------------------------------------
        questions = []
        prev_end = 0

        for gap_start, gap_end in gaps:
            # 区域高度不足则跳过（避免裁出细条）
            if gap_start - prev_end > min_gap * 2:
                questions.append(image[prev_end:gap_start, :])
            prev_end = gap_end

        # 最后一个区域
        if h - prev_end > min_gap * 2:
            questions.append(image[prev_end:h, :])

        logger.info("基于版面布局切题完成，共 %d 个区域", len(questions))
        return questions


# ============================================================================
# 便捷函数：完整预处理流程
# ============================================================================

def preprocess_paper(image_path: str) -> Dict[str, Any]:
    """
    试卷预处理完整流程

    【处理步骤】
    1. 读取图片
    2. 评估图片质量（清晰度、对比度、噪声）
    3. 根据质量决定是否降噪
    4. 保存处理结果到 temp_processed/
    5. 返回处理结果信息

    Args:
        image_path: 试卷图片路径

    Returns:
        {
            'quality': dict,           # 质量评估结果
            'processed_path': str,     # 处理后图片保存路径
            'original_shape': tuple,   # 原图尺寸
            'processed_shape': tuple,  # 处理后尺寸
        }

    Raises:
        ValueError: 图片无法读取时抛出
    """
    # ----------------------------------------------------------
    # 步骤1：读取图片
    # ----------------------------------------------------------
    image = cv2.imread(image_path)
    if image is None:
        raise ValueError("无法读取图片: %s" % image_path)

    logger.info("=" * 60)
    logger.info("开始处理试卷: %s", Path(image_path).name)

    # ----------------------------------------------------------
    # 步骤2：质量评估
    # ----------------------------------------------------------
    quality = PaperProcessor.assess_quality(image)

    # ----------------------------------------------------------
    # 步骤3：按需降噪
    # ----------------------------------------------------------
    if quality['needs_processing']:
        processed = PaperProcessor.preprocess(image, quality)
        logger.info("降噪处理完成，等级: %s", quality['processing_level'])
    else:
        processed = image
        logger.info("图片质量良好，跳过降噪处理")

    # ----------------------------------------------------------
    # 步骤4：保存处理结果
    # ----------------------------------------------------------
    # parents=True：确保多级目录也能创建
    output_dir = Path(config.ocr.TEMP_DIR)
    output_dir.mkdir(parents=True, exist_ok=True)

    stem = Path(image_path).stem
    processed_path = output_dir / ("processed_%s.jpg" % stem)
    cv2.imwrite(str(processed_path), processed)

    # ----------------------------------------------------------
    # 步骤5：返回结果
    # ----------------------------------------------------------
    return {
        'quality': quality,
        'processed_path': str(processed_path),
        'original_shape': image.shape,
        'processed_shape': processed.shape,
    }