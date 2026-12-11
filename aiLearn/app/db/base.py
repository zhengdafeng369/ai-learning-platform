# pylint: skip-file
"""
SQLAlchemy ORM 基类模块（预留）
============================
⚠️ 当前项目**不使用 ORM 模型**：
- 表结构由 Java 端维护，Python 侧不做建表
- 数据读写通过裸 SQL（`text()`）进行，见 task_scanner.py
- 本类保留是为了未来引入 ORM 模型时可直接复用

【如果未来要引入 ORM 模型】
1. 在 app/model/entity/ 下定义模型类，继承 Base
2. 仍然不要调用 create_all —— 表结构由 Java 维护
3. 模型仅用于查询映射（如 db.query(User)），不负责 DDL

【当前状态】
本文件无任何代码依赖，可安全保留或删除。
保留的目的是保持项目结构完整，方便未来扩展。
"""

from sqlalchemy.orm import DeclarativeBase


class Base(DeclarativeBase):
    """所有 ORM 模型的基类（当前项目未使用）"""
    pass


__all__ = ["Base"]