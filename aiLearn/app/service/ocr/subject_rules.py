"""从学科编码选择对应任务规则，同时兼容历史短名与中文名称。"""
import json
from pathlib import Path
from typing import Optional

from app.core.config import config

_RULES = json.loads(Path(__file__).with_name("subject_rules.json").read_text(encoding="utf-8"))
_ALIASES = {code.lower(): key for code, key in config.ocr.SUBJECT_SHORT_MAP.items()}
_ALIASES.update({alias: config.ocr.SUBJECT_SHORT_MAP[code] for alias, code in config.ocr.SUBJECT_ALIAS_MAP.items()})
_ALIASES.update({key.lower(): key for key in _RULES})
_ALIASES.update({"道德与法治": "Politics", "思想政治": "Politics"})


def subject_key(subject: Optional[str]) -> str:
    value = (subject or "").strip().lower()
    if value.startswith(("小学", "初中", "高中")):
        value = value[2:]
    return _ALIASES.get(value, "")


def subject_rule(subject: Optional[str], task: str) -> str:
    return _RULES.get(subject_key(subject), {}).get(task, "")


def canonical_subject(subject: Optional[str]) -> str:
    """保留学段，把旧的学科短名和中文标签归一化为上传接口枚举。"""
    if not subject:
        return "JHighSchool_Math"
    key = subject_key(subject)
    if not key:
        return subject
    value = subject.strip().lower()
    if value.startswith(("primaryschool_", "小学")):
        return f"PrimarySchool_{key}" if key in ("Math", "Chinese", "English") else subject
    prefix = "SHighSchool" if value.startswith(("shighschool_", "高中")) else "JHighSchool"
    return f"{prefix}_{key}"
