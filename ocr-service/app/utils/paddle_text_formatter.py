# pylint: skip-file
"""
OCR 文本格式化工具
=================
功能：
    - 清洗 OCR 识别结果
    - 清理多余空格、空行
    - 修正常见 OCR 错别字
    - 按题号拆分题目（辅助，不是主逻辑）

【设计原则】
1. **只做"清洗"，不做"美化"**：OCR 输出的首要目标是"尽量还原原文"，
   而不是把它变成带 markdown 装饰的排版文本。装饰符（====、###）
   会污染下游（前端展示、存 DB、再次 OCR）的数据，本版本移除。
2. **不动标点和换行结构**：OCR 已经给出了换行，进一步按标点切碎
   会破坏题干和选项的阅读顺序。
3. **CORRECTIONS 只放通用错别字**：特定试卷的修复不属于格式化层，
   应该由后处理服务（题库复用）处理。
"""

import re
from typing import List, Dict, Any

from app.core.logger import logger


class OCRTextFormatter:
    """OCR 文本格式化器（所有方法都是 classmethod，可直接通过类名调用）"""

    # ================================================================
    # 通用错别字修复
    # ================================================================
    # 只放"几乎所有试卷都会犯"的通用错误，不放特定题目的修复。
    # 特定试卷的修复请走 人工复核。
    CORRECTIONS = {
        '关理数': '无理数',      # "无" 被识别成 "关"
        '美理数': '无理数',      # "无" 被识别成 "美"
        '√=': '√',              # 根号后误识别出等号
    }

    # ================================================================
    # 对外接口
    # ================================================================
    @classmethod
    def format(cls, text: str, preserve_math: bool = True) -> str:
        """
        格式化 OCR 识别的文本（只清洗，不美化）

        Args:
            text: 原始识别文本
            preserve_math: 是否保留数学符号（当前实现始终保留，
                           参数为向后兼容而保留）

        Returns:
            清洗后的文本
        """
        if not text:
            return ""

        try:
            # 1. 基本清洗：空行、行尾空格
            text = cls._basic_clean(text)

            # 2. 通用错别字修复
            text = cls._fix_common_errors(text)

            # 3. 数学符号周围空格规范化（不改符号本身）
            if preserve_math:
                text = cls._normalize_math_spacing(text)

            # 4. 清理多余空格
            text = cls._clean_spaces(text)

            return text.strip()

        except Exception as e:
            logger.warning("OCR 文本格式化失败，返回原文: %s", e)
            return text

    # ================================================================
    # 内部步骤
    # ================================================================
    @classmethod
    def _basic_clean(cls, text: str) -> str:
        """空行折叠、行尾空格清理"""
        # 3 个以上连续换行折叠为 2 个（保留段落分隔）
        text = re.sub(r'\n{3,}', '\n\n', text)
        # 每行末尾的空格/制表符去掉
        text = '\n'.join(line.rstrip() for line in text.split('\n'))
        return text

    @classmethod
    def _fix_common_errors(cls, text: str) -> str:
        """通用错别字精确替换"""
        for wrong, correct in cls.CORRECTIONS.items():
            text = text.replace(wrong, correct)
        return text

    @classmethod
    def _normalize_math_spacing(cls, text: str) -> str:
        """
        规范化数学符号周围的空格，**不改变符号本身**

        原实现的 MATH_SYMBOLS 是符号到自身的映射，属于空操作，已删除。
        数学符号（√、π、∠ 等）在 OCR 输出里通常已经是正确字符，
        不需要做符号替换。这里只做"空格规范化"：
        - √ 和后面的数字之间不留空格：`√ 3` → `√3`
        - 分数符号 `/` 两侧不留空格：`3 / 4` → `3/4`
        """
        # √ 后面的空格去掉
        text = re.sub(r'√\s+', '√', text)
        # √ 后面紧跟 ( 的不动（√(x+1) 本来就是标准写法）
        # 分数 / 两侧空格去掉（仅当两侧都是数字）
        text = re.sub(r'(\d)\s*/\s*(\d)', r'\1/\2', text)
        return text

    @classmethod
    def _clean_spaces(cls, text: str) -> str:
        """清理多余空格"""
        # 连续多个空格合并为一个（不跨行处理）
        text = re.sub(r' {2,}', ' ', text)
        # 中文标点前的空格移除
        text = re.sub(r'\s+([，。！？；：、）])', r'\1', text)
        # 中文标点后的空格移除
        text = re.sub(r'([（，。！？；：、])\s+', r'\1', text)
        # 括号内两端空格移除
        text = re.sub(r'\(\s+', '(', text)
        text = re.sub(r'\s+\)', ')', text)
        return text

    # ================================================================
    # 按题号拆分（辅助功能）
    # ================================================================
    @classmethod
    def extract_questions(cls, text: str) -> List[Dict[str, Any]]:
        """
        按题号拆分题目

        【重要说明】
        这是一个**基于文本的粗略拆分**，只适合"OCR 结果已经是规范文本"
        的场景。真正的切题请用 ocr_service._process_with_split
        （它基于 OCR 识别出的题号行坐标进行图片裁剪 + 二次识别）。

        【修复的 bug】
        - 题号位数限制为 1-3 位，避免 "12." 被切成 "1" 和 "2"
        - 题号必须位于行首（可缩进），避免正文里的数字被误判
        - 内容允许包含数字（原实现 `[^\d]+?` 会在数字处切断）

        Args:
            text: 已格式化的文本

        Returns:
            [{"number": int, "content": str, "order": int}, ...]
        """
        if not text:
            return []

        questions: List[Dict[str, Any]] = []

        # 题号：行首可缩进 + 1~3 位数字 + 分隔符（. 、 ) ））
        # 内容：到下一个题号行为止
        pattern = re.compile(
            r'(?:^|\n)\s*(\d{1,3})\s*[、．.．)）]\s*(.+?)(?=(?:^|\n)\s*\d{1,3}\s*[、．.．)）]|\Z)',
            re.DOTALL,
        )

        for idx, match in enumerate(pattern.finditer(text), 1):
            try:
                number = int(match.group(1))
            except (ValueError, TypeError):
                continue
            content = match.group(2).strip()
            if not content:
                continue
            questions.append({
                "number": number,
                "content": content,
                "order": idx,
            })

        return questions


# ============================================================
# 便捷函数（对外接口不变）
# ============================================================
def format_ocr_text(text: str, preserve_math: bool = True) -> str:
    """
    格式化 OCR 文本（快捷函数）

    Args:
        text: 原始 OCR 文本
        preserve_math: 是否保留数学符号（当前实现始终保留）

    Returns:
        清洗后的文本
    """
    return OCRTextFormatter.format(text, preserve_math)


def process_ocr_result(ocr_result: Dict[str, Any]) -> Dict[str, Any]:
    """
    处理完整的 OCR 结果字典

    在原始结果上追加 `formatted_text` 字段，若提取到题目则追加
    `questions` / `question_count`。

    Args:
        ocr_result: OCR 服务返回的结果

    Returns:
        处理后的结果
    """
    if not isinstance(ocr_result, dict):
        return ocr_result
    if not ocr_result.get('success'):
        return ocr_result

    try:
        original_text = ocr_result.get('text', '')
        formatted_text = format_ocr_text(original_text)
        ocr_result['formatted_text'] = formatted_text

        questions = OCRTextFormatter.extract_questions(formatted_text)
        if questions:
            ocr_result['questions'] = questions
            ocr_result['question_count'] = len(questions)
    except Exception as e:
        # 格式化失败不影响主流程，原样返回
        logger.warning("process_ocr_result 格式化失败: %s", e)

    return ocr_result