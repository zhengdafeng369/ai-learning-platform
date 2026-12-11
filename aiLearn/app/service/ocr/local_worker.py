# pylint: skip-file
"""
本地 PaddleOCR 单页识别子进程入口
================================
功能：
    - 在独立进程中完成单页识别，结果写入指定的 JSON 文件
    - 由 `OCRService._recognize_local_page_isolated` 调用

【为什么单独起进程】
PaddleOCR 底层是原生代码，大图偶发 APPCRASH（Windows 事件日志可查）。
原生崩溃无法被 try/except 捕获，会直接杀掉整个服务进程。
放到子进程后，崩溃只表现为"当前页识别失败"，其余页面与接口不受影响。

【调用方式】
python -m app.service.ocr.local_worker <图片路径> <输出JSON路径> [1|0]
    1 = 开启切题模式（默认），0 = 整图识别
"""

# ============================================================
# 环境变量（必须早于 paddle 相关 import）
# ============================================================
import os

os.environ.setdefault("KMP_DUPLICATE_LIB_OK", "TRUE")  # 允许 OpenMP 运行库重复加载
os.environ.setdefault("OMP_NUM_THREADS", "1")          # 限制 OpenMP 线程数

# ============================================================
# 标准库导入
# ============================================================
import json   # 结果序列化
import sys    # 命令行参数与退出码

# ============================================================
# 项目内部导入
# ============================================================
import app.core.env  # 先加载 .env，保证配置/日志初始化顺序正确
from app.core.logger import logger, reset_trace_id, set_trace_id
from app.service.ocr.ocr_service import OCRService


def main() -> int:
    """子进程入口：识别单页并写 JSON，成功返回 0"""
    if len(sys.argv) < 3:
        print("usage: python -m app.service.ocr.local_worker <image> <out.json> [1|0]", file=sys.stderr)
        return 2

    image_path = sys.argv[1]
    out_path = sys.argv[2]
    # 第三个参数缺省视为开启切题
    split_questions = (len(sys.argv) < 4) or sys.argv[3] != "0"

    # 子进程内存独立，父调用通过环境变量传递追踪编号。
    token = set_trace_id(os.environ.get("OCR_PARENT_TRACE_ID", "-"))
    try:
        result = OCRService._recognize_with_local(
            image_path=image_path,
            original_filename=os.path.basename(image_path),
            min_confidence=0.0,
            preprocess=True,
            split_questions=split_questions,
        )
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(result, f, ensure_ascii=False)
        return 0
    except Exception:  # 父进程根据退出码将本页标为失败。
        logger.exception("本地 OCR 子进程识别失败")
        return 1
    finally:
        reset_trace_id(token)


if __name__ == "__main__":
    sys.exit(main())
