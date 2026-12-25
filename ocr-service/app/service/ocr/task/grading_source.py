"""Persist provenance without copying photographs, OCR text or student answers."""
import json
from collections import Counter

from sqlalchemy import text


def record_grading_source(db, practice_id, settings, collector, *, kind="full_ocr", question_id=None,
                          paper_provider=None, paper_reused=False, records=(), answer_sheet=False, reference_events=()):
    calls = Counter((entry["model"], entry["stage"]) for entry in collector.records())
    details = {
        "reference_completion": list(reference_events),
        "paper_reused": paper_reused,
        "answer_sheet": answer_sheet,
        "calls": [
            {"model": model, "stage": stage, "count": count}
            for (model, stage), count in sorted(calls.items())
        ],
        "questions": [
            {"question_id": str(row[0]), "number": str(row[1]),
             "handwriting_source": row[2].get("handwriting_source"),
             "handwriting_check": row[2].get("handwriting_check"),
             "recognition_provider": row[2].get("recognition_provider"),
             "recognition_route": row[2].get("recognition_route"),
             "recognition_route_reason": row[2].get("recognition_route_reason"),
             "question_key": row[2].get("question_key"),
             "scope_key": row[2].get("scope_key"),
             "anchor_source": row[2].get("anchor_source"),
             "recognition_source": row[2].get("recognition_source"),
             "grading_source": row[2].get("grading_source") or ("local_compare" if row[2].get("_local_graded")
                                else "deepseek_api" if row[2].get("_ai_graded") else "unverified" if row[4] == "ungraded" else None),
             "provider_outcome": row[2].get("provider_outcome"),
             "answer_sheet_match": row[2].get("answer_sheet_match"),
             "match_outcome": row[2].get("match_outcome"),
             "review_reason_code": row[2].get("review_reason_code"),
             "matching": row[2].get("matching"),
             "ocr_diagnostic": row[2].get("ocr_diagnostic") or row[2].get("review_reason"),
             "figure_redrawn": bool(row[2].get("figure_redrawn")),
             "status": row[4],
             "reference_source": row[2].get("reference_source"),
             **({"original_display_content": row[2]["original_display_content"]}
                if row[2].get("original_display_content") else {}),
             "reference_details_missing": row[2].get("reference_details_missing")}
            for row in records
        ],
    }
    db.execute(text("""
        INSERT INTO t_practice_grading_source(practice_id, question_id, source_kind, paper_provider,
            handwriting_provider, figure_mode, settings_revision, details)
        VALUES (:practice, :question, :kind, :paper, :handwriting, :figure, :revision, :details)
        """), {
        "practice": practice_id, "question": question_id, "kind": kind, "paper": paper_provider,
        "handwriting": settings.handwriting_provider, "figure": settings.figure_mode,
        "revision": settings.revision, "details": json.dumps(details, ensure_ascii=False),
    })
