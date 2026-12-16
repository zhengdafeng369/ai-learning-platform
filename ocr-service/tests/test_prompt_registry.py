"""提示词注册表回归测试。

``PRE_MIGRATION_SHA256`` 是在迁移前从 ``aliyun_vision/settings.py`` 的原始字符串常量
计算出来的指纹。它锁定了迁移「只搬家、不改字」这一前提：只要有人顺手改了提示词文案、
或 loader 多吃了/少吃了换行，这里的断言就会失败。
改文案属于业务变更，请同时更新本表与 ``prompts/manifest.json`` 的 sha256 和 version。
"""
import hashlib

import pytest

from app.prompt_registry import PromptError, PromptRegistry

PRE_MIGRATION_SHA256 = {
    "vision.figure.describe.math":
        "eb3b58c1afad663461550fe79ae4b0f86ac18853eda50edc6e050cc70375fc26",
    "vision.figure.describe.physics":
        "332fd6ab8834cf7292349a0d082b7f46641f0034c405ace28019dc8c84a614fc",
    "vision.figure.describe.chemistry":
        "6e8d7d99017e93ffc12585e0c19e05e3d9bd54192a6de9198841165e051c21af",
    "vision.figure.describe.generic":
        "76ecec150d5fafd46f52049ae81ef8c4fae9c6b46b6eecb8c7edc3ab69947cb8",
    "vision.handwriting.objective":
        "e17ec00d81fbcd6a4bbc3e37b3bf6ca9901a6fddfd6fae783c922b64d951cdb5",
    "vision.handwriting.choice":
        "752bb8ed3fba355d3aa7e75e4a02eacca70186dae1d8ce202ea60badb0c5f46b",
    "vision.handwriting.long":
        "e612c938e57ff9543e95f103a28b159524b549e011a80d9e7b97ebfb9d702b85",
    "vision.handwriting.blank_check":
        "fbe0fb1ca692a5c35acea06b7c3eec0d0f7eccd1c6c55a4482a4867a9433897e",
    "vision.end_to_end.recognize":
        "1c536f49ce09b4ceadde898c2be512a085ff07cdfd846c670712f600ccacb676",
}


def _sha(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


@pytest.fixture(scope="module")
def registry() -> PromptRegistry:
    return PromptRegistry()


def test_text_is_byte_identical_to_pre_migration(registry):
    """迁移前后提示词必须逐字节一致。"""
    for name, expected in PRE_MIGRATION_SHA256.items():
        assert _sha(registry.text(name)) == expected, f"{name} 文本已漂移"


def test_manifest_lists_every_pre_migration_prompt(registry):
    """清单不能漏项，也不能多出未纳入指纹表的提示词（新增提示词请同步补指纹）。"""
    assert set(registry.names()) == set(PRE_MIGRATION_SHA256)


def test_manifest_metadata_is_complete(registry):
    """每条提示词都要有版本、归属方与文件路径。"""
    for name in registry.names():
        info = registry.info(name)
        assert info.version, name
        assert info.owner, name
        assert info.file.endswith(".md"), name
        assert info.chars > 0, name


def test_label_contains_version(registry):
    assert registry.label("vision.handwriting.objective") == "vision.handwriting.objective@1.0.0"


def test_unknown_prompt_is_rejected(registry):
    with pytest.raises(PromptError):
        registry.text("vision.not.exists")


def test_undeclared_variable_is_rejected(registry):
    with pytest.raises(PromptError):
        registry.render("vision.handwriting.objective", {"subject": "数学"})


def test_trailing_editor_newline_is_not_part_of_prompt(registry):
    """文件末尾换行是编辑器习惯，不应进入提示词正文。"""
    assert registry.text("vision.handwriting.blank_check").endswith("只回答一个词：有 或 无。")
