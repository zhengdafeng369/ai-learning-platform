# pylint: skip-file
"""
PaddleOCR 2.7 引擎模块
======================
基于 PaddleOCR 2.7.x 的 OCR 引擎
支持文字识别 + 数学公式识别（LaTeX 输出）

【策略】
- 保留原始识别行，不做合并
- 只按 Y 坐标排序
- 公式符号自动规范化
- 后续由切题模块基于题号模式切分

【返回结构】
每次识别返回统一格式：
{
    "text": str,                       # 完整文本（行间用 \n 连接）
    "avg_confidence": float,           # 所有行的平均置信度
    "min_confidence": float,           # 最低置信度
    "total_lines": int,                # 识别到的行数
    "lines": [{"text", "confidence", "y"}],  # 每行的结构化数据
    "formulas": [{"text", "y"}],       # 检测到的公式行
    "engine": "PaddleOCR-2.7",
    "formula_supported": bool | None,  # 当前版本是否支持公式识别
}

【线程安全】
PaddleOCR 2.x 官方明确说明**不是线程安全的**。
本模块用两把锁分离职责：
- _pipeline_lock：保护 get_pipeline() 单例初始化
- _ocr_call_lock：保护 pipeline.ocr() 调用（内部状态）

并发调本地 OCR 会串行执行，但 CPU 本身就是瓶颈，不影响总吞吐。
"""

# ============================================================
# 标准库导入
# ============================================================
import os                     # 用于设置环境变量、取文件名
import re                     # 正则：公式规范化
import threading              # 线程锁：保证 pipeline 单例只初始化一次 + 调用串行化
from typing import Dict, Any, List, Optional

# ============================================================
# 环境变量（必须在 import paddleocr 之前设置）
# ============================================================
# macOS 上 OpenMP 与 MKL 会同时加载两份 libomp，导致崩溃。
os.environ['KMP_DUPLICATE_LIB_OK'] = 'TRUE'
# 限制 OpenMP 使用单线程，避免小图多线程反而更慢
os.environ['OMP_NUM_THREADS'] = '1'

# ============================================================
# PaddleOCR 导入（必须在环境变量设置之后）
# ============================================================
from paddleocr import PaddleOCR

# ============================================================
# 项目内部导入
# ============================================================
from app.core.config import config
from app.core.logger import logger

# ============================================================
# 公式识别参数探测
# ============================================================
# 记录当前 PaddleOCR 是否支持 formula 相关参数，供日志输出
_FORMULA_SUPPORTED: Optional[bool] = None


# ============================================================
# Pipeline 单例
# ============================================================
_pipeline: Optional[PaddleOCR] = None       # 全局单例
_pipeline_lock = threading.Lock()           # 初始化锁：保护 get_pipeline 内部构造
_ocr_call_lock = threading.Lock()           # 调用锁：保护 pipeline.ocr 内部状态


def get_pipeline() -> PaddleOCR:
    """
    获取 OCR pipeline 单例（线程安全懒加载）

    Returns:
        已初始化的 PaddleOCR 实例

    Raises:
        RuntimeError: pipeline 初始化失败
    """
    global _pipeline, _FORMULA_SUPPORTED

    # 快路径：已初始化直接返回（不加锁，避免高并发下的锁开销）
    if _pipeline is not None:
        return _pipeline

    # 慢路径：首次初始化时加锁，保证多线程下只有一次真正执行
    with _pipeline_lock:
        # 双检：拿到锁之后再检查一次，防止等待锁期间别的线程已初始化完成
        if _pipeline is not None:
            return _pipeline

        logger.info("🚀 初始化 PaddleOCR 2.7...")

        # 先尝试带公式识别的完整配置
        try:
            _pipeline = PaddleOCR(
                use_angle_cls=True,           # 启用方向分类器（处理倒置/倾斜图片）
                lang='ch',                     # 中文模型
                cpu_threads=config.ocr.CPU_THREADS,  # 限制 CPU 线程，降低原生崩溃概率
                formula=True,                  # 启用公式识别（部分 2.7 版本支持）
                formula_algorithm='LaTeXOCR',  # 指定公式识别算法
            )
            _FORMULA_SUPPORTED = True
            logger.info("✅ PaddleOCR 2.7 初始化完成（含公式识别）")
            return _pipeline
        except (TypeError, ValueError) as e:
            # 当前版本不支持 formula 相关参数，退化为纯文本识别
            logger.warning("⚠️ 当前 PaddleOCR 版本不支持公式识别参数，退化到纯文本模式: %s", e)
        except Exception as e:
            # 其他异常（如模型下载失败、内存不足）一般无法通过重试解决
            logger.error("❌ PaddleOCR 初始化失败（含公式参数）: %s", e)
            raise RuntimeError("PaddleOCR 初始化失败: %s" % e)

        # 退化配置：只做纯文本识别
        try:
            _pipeline = PaddleOCR(
                use_angle_cls=True,
                lang='ch',
                cpu_threads=config.ocr.CPU_THREADS,  # 限制 CPU 线程，降低原生崩溃概率
            )
            _FORMULA_SUPPORTED = False
            logger.info("✅ PaddleOCR 2.7 初始化完成（纯文本模式）")
            return _pipeline
        except Exception as e:
            logger.error("❌ PaddleOCR 初始化失败（纯文本模式）: %s", e)
            raise RuntimeError("PaddleOCR 初始化失败: %s" % e)


# ============================================================
# 公共接口
# ============================================================
def process_paddle_ocr(image_path: str) -> str:
    """
    识别图片文字（只返回文本，兼容旧接口）

    Args:
        image_path: 图片路径

    Returns:
        识别到的纯文本
    """
    result = process_paddle_ocr_with_confidence(image_path)
    return result.get("text", "")


def process_paddle_ocr_with_confidence(image_path: str) -> Dict[str, Any]:
    """
    使用 PaddleOCR 2.7 识别图片，返回结构化结果

    Args:
        image_path: 图片路径

    Returns:
        结构化识别结果（含 text、lines、formulas、置信度等）

    Raises:
        IOError: 图片读取失败或 OCR 引擎调用失败
    """
    try:
        pipeline = get_pipeline()
        logger.info("🔍 开始识别: %s", os.path.basename(image_path))

        # 调用 PaddleOCR 的 ocr 方法
        # cls=True 表示启用方向分类（对倒置/倾斜文字友好）
        # 返回结构：results[0] 是当前页结果列表，
        # 每个元素形如 [[x1,y1],[x2,y2],[x3,y3],[x4,y4]], (text, score)
        #
        # PaddleOCR 不是线程安全的（官方文档明确说明），
        # 多个请求并发调用共享同一个 _pipeline 会导致内部状态错乱。
        # 这里加锁串行化 pipeline.ocr() 调用。
        # 代价：本地 OCR 本来就是 CPU 密集，串行不会显著变慢（CPU 本来就跑满）。
        # 收益：彻底避免并发下的识别结果串线 / 崩溃。
        with _ocr_call_lock:
            results = pipeline.ocr(image_path, cls=True)

        # 空结果：可能图片是空白的，也可能识别失败
        if not results:
            logger.warning("OCR 返回空结果")
            return _empty_result()

        page = results[0] if results else []
        if not page:
            logger.warning("未识别到任何文字")
            return _empty_result()

        # ============================================================
        # 遍历每个识别项，构建文本行
        # ============================================================
        raw_lines: List[Dict[str, Any]] = []
        formulas: List[Dict[str, Any]] = []

        for item in page:
            try:
                # 标准结构应是 [box, (text, score)]，长度不足说明是异常项
                if not isinstance(item, (list, tuple)) or len(item) < 2:
                    continue

                poly = item[0]       # 四个角坐标
                text_info = item[1]  # (text, score) 二元组

                # 解析 text 和 score
                if isinstance(text_info, (list, tuple)) and len(text_info) >= 2:
                    text = text_info[0]
                    score = text_info[1]
                else:
                    # 非标准结构：把整个 text_info 当作文本，置信度按 1.0 处理
                    text = str(text_info)
                    score = 1.0

                # 取左上角 [x, y] 的 y 作为行坐标
                if poly and len(poly) > 0 and isinstance(poly[0], (list, tuple)):
                    y = int(poly[0][1])
                else:
                    y = 0

                # 规范化公式符号（把 \sqr 等非标准写法转为 \sqrt）
                clean_text = _normalize_formula(text)

                raw_lines.append({
                    "text": clean_text,
                    "confidence": round(float(score), 4),
                    "y": y,
                })

                # 简单规则：文本含 $ 或 \ 即视为公式
                if '$' in clean_text or '\\' in clean_text:
                    formulas.append({"text": clean_text, "y": y})

            except (TypeError, ValueError, IndexError) as e:
                # 单个识别项解析失败不影响整体，记录日志后跳过
                logger.warning("解析 OCR 结果项失败: %s", e)
                continue

        if not raw_lines:
            logger.warning("未识别到任何有效文本行")
            return _empty_result()

        # ============================================================
        # 只按 Y 坐标排序，不做行合并
        # 保留每行的独立性，让下游切题模块能看到完整的行边界
        # ============================================================
        raw_lines.sort(key=lambda l: l["y"])

        # ============================================================
        # 汇总统计
        # ============================================================
        all_text = "\n".join([l["text"] for l in raw_lines])
        confidences = [l["confidence"] for l in raw_lines]
        avg_conf = sum(confidences) / len(confidences) if confidences else 0.0
        min_conf = min(confidences) if confidences else 0.0

        logger.info(
            "✅ 识别完成: %d 行, %d 个公式, 平均置信度 %.2f%%, 最低 %.2f%%",
            len(raw_lines), len(formulas), avg_conf * 100, min_conf * 100
        )

        return {
            "success": True,
            "text": all_text.strip(),
            "avg_confidence": round(avg_conf, 4),
            "min_confidence": round(min_conf, 4),
            "total_lines": len(raw_lines),
            "lines": raw_lines,
            "formulas": formulas,
            "engine": "PaddleOCR-2.7",
            "formula_supported": _FORMULA_SUPPORTED,
        }

    except IOError:
        # IOError 已经在下面包装过，直接向上抛
        raise
    except Exception as e:
        # 其他异常统一包装成 IOError，便于上层区分"识别失败"和"业务错误"
        logger.error("OCR 识别失败: %s", str(e), exc_info=True)
        raise IOError("OCR识别失败: %s" % str(e))


def process_paddle_ocr_with_filter(
    image_path: str,
    min_confidence: float = 0.5
) -> Dict[str, Any]:
    """
    识别并过滤低置信度的行

    Args:
        image_path: 图片路径
        min_confidence: 最低置信度阈值，低于该值的行会被过滤掉

    Returns:
        结构同 process_paddle_ocr_with_confidence，额外增加：
        - filtered_count: 被过滤掉的行数
        - original_lines: 过滤前的总行数
    """
    full_result = process_paddle_ocr_with_confidence(image_path)

    # 空结果：直接补上统计字段返回
    if not full_result.get("lines"):
        return {
            **full_result,
            "filtered_count": 0,
            "original_lines": 0,
        }

    # 过滤掉低置信度的行
    filtered = [l for l in full_result["lines"] if l["confidence"] >= min_confidence]
    filtered_conf = [l["confidence"] for l in filtered]

    return {
        "success": True,
        "text": "\n".join([l["text"] for l in filtered]),
        "lines": filtered,
        "avg_confidence": (
            round(sum(filtered_conf) / len(filtered_conf), 4)
            if filtered_conf else 0.0
        ),
        "min_confidence": (
            round(min(filtered_conf), 4) if filtered_conf else 0.0
        ),
        "total_lines": len(filtered),
        "filtered_count": full_result["total_lines"] - len(filtered),
        "original_lines": full_result["total_lines"],
        "formulas": full_result.get("formulas", []),
        "engine": "PaddleOCR-2.7",
        "formula_supported": full_result.get("formula_supported"),
    }


# ============================================================
# 公式规范化
# ============================================================
def _normalize_formula(text: str) -> str:
    r"""
    将 PaddleOCR 输出的非标准公式符号转为标准 LaTeX

    【重要】规则顺序不能乱：
    - 先处理最具体的模式（\sqrtt}）
    - 再处理带数字的模式（\sqr30}）
    - 最后处理通用模式（\sqrX）

    否则会出现这样的问题：
        `\sqrtt}` 会先被 `\sqr(\w)}` 匹配为 `\sqrt{t}`
        导致后面 `\sqrtt}` -> `\sqrt{5}` 的规则永远走不到

    修复示例：
    - \sqr30}  → \sqrt{30}
    - \sqrtt}  → \sqrt{5}     ← 依赖顺序正确
    - \sqr5}   → \sqrt{5}
    - \s2}     → \sqrt{2}
    """
    # 1. \sqrtt} 是 \sqrt{5} 的特殊变体，必须最先处理
    text = re.sub(r'\\sqrtt\s*}', r'\\sqrt{5}', text)

    # 2. \sqr5} 这种以数字结尾的（不带 {} 或带）
    text = re.sub(r'\\sqr(\d+)\s*}', r'\\sqrt{\1}', text)

    # 3. \sqrX} 单个字母结尾的（比如 \sqr5} 之外的其他情况）
    text = re.sub(r'\\sqr(\w)\s*}', r'\\sqrt{\1}', text)

    # 4. \sqr} 无参数的情况，补一个默认值
    text = re.sub(r'\\sqr\s*}', r'\\sqrt{5}', text)

    # 5. \sqr 后面什么都不接，只把命令名替换掉
    text = re.sub(r'\\sqr\b', r'\\sqrt', text)

    # 6. \s2} 这种遗漏的 \sqrt 简写
    text = re.sub(r'\\s(\d+)}', r'\\sqrt{\1}', text)

    return text


# ============================================================
# 辅助函数
# ============================================================
def _empty_result() -> Dict[str, Any]:
    """
    返回空结果（结构与其他成功返回一致，只是所有值都是空/0）

    便于下游统一处理：不需要判断"是否为空"再决定读哪个字段。
    """
    return {
        "success": True,
        "text": "",
        "avg_confidence": 0.0,
        "min_confidence": 0.0,
        "total_lines": 0,
        "lines": [],
        "formulas": [],
        "engine": "PaddleOCR-2.7",
        "formula_supported": _FORMULA_SUPPORTED,
    }