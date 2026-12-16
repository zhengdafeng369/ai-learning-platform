"""提示词注册表：从仓库根 ``prompts/`` 读取提示词文本，启动期校验后供业务代码调用。

设计约束（P0 试点）：
- 提示词文本以文件为唯一来源，随代码发版；本模块不引入任何第三方依赖。
- 清单 ``prompts/manifest.json`` 记录 name / version / 文件路径 / 变量 / sha256，
  加载时逐条比对 sha256，任何文本漂移都会立即抛错，避免"以为没改"。
- 只支持 ``{{var}}`` 变量替换与 ``{{fragment:name}}`` 片段插入，不做循环与条件，
  避免提示词变成一门需要学习的语言。
- ``settings.py`` 等调用点继续用原有常量名，本模块只负责取文本，不改变调用链。
"""
from __future__ import annotations

import hashlib
import json
import os
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, Iterable, Mapping, Tuple

# 仓库根目录：app/prompt_registry.py → 上一级是 ocr-service → 再上一级是仓库根。
_DEFAULT_DIR = Path(__file__).resolve().parents[2] / "prompts"
_VAR_PATTERN = re.compile(r"\{\{\s*([a-zA-Z_][a-zA-Z0-9_]*)\s*\}\}")
_FRAGMENT_PATTERN = re.compile(r"\{\{\s*fragment:([a-zA-Z0-9_.-]+)\s*\}\}")


class PromptError(RuntimeError):
    """提示词缺失、校验失败或变量未声明时抛出。"""


@dataclass(frozen=True)
class PromptInfo:
    """单条提示词的注册信息。"""

    name: str
    version: str
    file: str
    owner: str
    variables: Tuple[str, ...]
    sha256: str
    chars: int

    @property
    def label(self) -> str:
        """写日志用的短标识，形如 ``vision.handwriting.objective@1.0.0``。"""
        return f"{self.name}@{self.version}"


class PromptRegistry:
    """提示词注册表：一次性加载清单与文本，之后只做内存渲染。"""

    def __init__(self, prompt_dir: str | os.PathLike | None = None) -> None:
        self._dir = Path(prompt_dir or os.environ.get("PROMPT_DIR") or _DEFAULT_DIR).resolve()
        self._manifest_path = self._dir / "manifest.json"
        self._texts: Dict[str, str] = {}
        self._infos: Dict[str, PromptInfo] = {}
        self._fragments: Dict[str, str] = {}
        self._load()

    # ------------------------------------------------------------------ 加载

    def _load(self) -> None:
        if not self._manifest_path.is_file():
            raise PromptError(f"提示词清单不存在：{self._manifest_path}")
        try:
            manifest = json.loads(self._manifest_path.read_text(encoding="utf-8"))
        except json.JSONDecodeError as exc:
            raise PromptError(f"提示词清单不是合法 JSON：{exc}") from exc
        entries = manifest.get("prompts")
        if not isinstance(entries, list) or not entries:
            raise PromptError("提示词清单缺少 prompts 数组")
        for entry in entries:
            name = entry.get("name")
            if not name or name in self._infos:
                raise PromptError(f"提示词名称缺失或重复：{name}")
            text = self._read_text(entry)
            info = PromptInfo(
                name=name,
                version=entry.get("version", "0.0.0"),
                file=entry["file"],
                owner=entry.get("owner", ""),
                variables=tuple(entry.get("variables") or ()),
                sha256=entry.get("sha256", ""),
                chars=len(text),
            )
            self._verify(info, text)
            self._texts[name] = text
            self._infos[name] = info

    def _read_text(self, entry: Mapping) -> str:
        path = self._dir / entry["file"]
        if not path.is_file():
            raise PromptError(f"提示词文件不存在：{path}")
        text = path.read_text(encoding="utf-8")
        # 约定：文件内容 = 提示词正文 + 一个换行。正文本身以换行结尾时（例如 end_to_end），
        # 文件会以两个换行结尾；这里只去掉作为文件格式的那一个。
        return text[:-1] if text.endswith("\n") else text

    def _verify(self, info: PromptInfo, text: str) -> None:
        actual = hashlib.sha256(text.encode("utf-8")).hexdigest()
        if info.sha256 and actual != info.sha256:
            raise PromptError(
                f"提示词指纹不一致：{info.name} 期望 {info.sha256[:12]} 实际 {actual[:12]}，"
                "改文案后请同步更新 manifest.json 的 sha256 与 version"
            )
        declared = set(info.variables)
        used = {match.group(1) for match in _VAR_PATTERN.finditer(text)}
        unused = used - declared
        if unused:
            raise PromptError(f"提示词 {info.name} 使用了未声明的变量：{sorted(unused)}")
        for fragment in _FRAGMENT_PATTERN.findall(text):
            self._fragment(fragment)

    def _fragment(self, name: str) -> str:
        if name in self._fragments:
            return self._fragments[name]
        path = self._dir / "fragments" / f"{name}.zh.md"
        if not path.is_file():
            raise PromptError(f"片段不存在：{path}")
        text = path.read_text(encoding="utf-8")
        self._fragments[name] = text[:-1] if text.endswith("\n") else text
        return self._fragments[name]

    # ------------------------------------------------------------------ 对外

    def info(self, name: str) -> PromptInfo:
        """返回注册信息，未知名称直接抛错。"""
        try:
            return self._infos[name]
        except KeyError as exc:
            raise PromptError(f"未注册的提示词：{name}") from exc

    def label(self, name: str) -> str:
        """写日志用标识，形如 ``vision.handwriting.objective@1.0.0``。"""
        return self.info(name).label

    def render(self, name: str, variables: Mapping[str, object] | None = None) -> str:
        """渲染提示词：先插入片段，再替换 ``{{var}}``；缺少变量时抛错。"""
        text = self._texts[self.info(name).name]
        for fragment in _FRAGMENT_PATTERN.findall(text):
            text = text.replace(f"{{{{fragment:{fragment}}}}}", self._fragment(fragment))
        values = dict(variables or {})
        declared = set(self._infos[name].variables)
        missing = declared - set(values)
        if missing:
            raise PromptError(f"提示词 {name} 缺少变量：{sorted(missing)}")
        for key, value in values.items():
            if key not in declared:
                raise PromptError(f"提示词 {name} 未声明变量：{key}")
            text = _VAR_PATTERN.sub(lambda m, k=key, v=str(value): v if m.group(1) == k else m.group(0), text)
        return text

    def text(self, name: str) -> str:
        """取无变量的提示词原文。"""
        return self.render(name)

    def names(self) -> Iterable[str]:
        """已注册的全部提示词名称。"""
        return tuple(self._infos)


registry = PromptRegistry()
