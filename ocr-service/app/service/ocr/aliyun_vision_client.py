# app/service/ocr/aliyun_vision_client.py
"""兼容薄壳：所有实现已迁移到 aliyun_vision/ 子包，此处只做 re-export。

保留该文件是为了让现有 `from app.service.ocr.aliyun_vision_client import AliyunVisionClient`
不必修改。新代码建议直接 `from app.service.ocr.aliyun_vision import AliyunVisionClient`。
"""
from app.service.ocr.aliyun_vision import AliyunVisionClient

__all__ = ["AliyunVisionClient"]