# app/service/ocr/task_scanner.py
"""兼容薄壳：实现已拆分到 app/service/ocr/task/ 子包。

保留该文件是为了让现有 `from app.service.ocr.task_scanner import get_scanner`
不必修改。新代码建议直接 `from app.service.ocr.task import TaskScanner, get_scanner`。
"""
from app.service.ocr.task import TaskScanner, get_scanner

__all__ = ["TaskScanner", "get_scanner"]