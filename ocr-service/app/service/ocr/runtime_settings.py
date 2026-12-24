"""Platform-wide settings captured once per OCR or grading job."""
from dataclasses import dataclass

from sqlalchemy import text
from sqlalchemy.exc import ProgrammingError


VOLCENGINE = "volcengine"


@dataclass(frozen=True)
class RuntimeSettings:
    paper_provider: str = VOLCENGINE
    handwriting_provider: str = VOLCENGINE
    figure_mode: str = VOLCENGINE
    answer_match_ai: bool = True
    revision: int = 0

    @property
    def ocr_route(self):
        return VOLCENGINE

    @property
    def paper_cache_profile(self):
        return "volcengine-cut-v1"


def load_runtime_settings(connection=None):
    if connection is None:
        from app.db.database import engine
        with engine.connect() as owned_connection:
            return load_runtime_settings(owned_connection)
    try:
        row = connection.execute(text("""
            SELECT answer_match_ai, revision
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
    return RuntimeSettings(answer_match_ai=bool(values["answer_match_ai"]),
                           revision=values["revision"])
