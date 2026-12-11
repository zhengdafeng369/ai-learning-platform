"""Platform-wide settings captured once per OCR or grading job."""
from dataclasses import dataclass

from sqlalchemy import text
from sqlalchemy.exc import ProgrammingError


@dataclass(frozen=True)
class RuntimeSettings:
    paper_provider: str = "baidu"
    handwriting_provider: str = "baidu"
    figure_mode: str = "baidu"
    answer_match_ai: bool = True
    vision_fallback: bool = False
    revision: int = 0
    baidu_anchor_fallback: bool = False
    baidu_handwriting_check: bool = False

    @property
    def ocr_route(self):
        return self.paper_provider

    @property
    def paper_cache_profile(self):
        return "baidu-native-cut-v6" if self.ocr_route == "baidu" else f"independent-ocr-v4:{self.ocr_route}"


def load_runtime_settings(connection=None):
    if connection is None:
        from app.db.database import engine
        with engine.connect() as owned_connection:
            return load_runtime_settings(owned_connection)
    try:
        row = connection.execute(text("""
            SELECT paper_provider, answer_match_ai, revision
            FROM t_ai_runtime_settings WHERE id=1
        """)).mappings().first()
    except ProgrammingError as error:
        # Support deployments before the settings migration is applied.
        if getattr(error.orig, "args", (None,))[0] != 1146:
            raise
        return RuntimeSettings()
    if not row:
        return RuntimeSettings()
    values = dict(row)
    route = values["paper_provider"] if values["paper_provider"] in ("baidu", "aliyun", "volcengine") else "baidu"
    return RuntimeSettings(paper_provider=route, handwriting_provider=route, figure_mode=route,
                           answer_match_ai=bool(values["answer_match_ai"]), revision=values["revision"])
