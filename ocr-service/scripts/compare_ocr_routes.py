"""Compare independent OCR results for local source images without updating grades."""

import argparse
import json
from pathlib import Path

from app.core import env  # Load worker configuration before importing OCR.
from app.service.ocr.independent_routes import ROUTES
from app.service.ocr.ocr_service import OCRService
from app.service.ocr.runtime_settings import RuntimeSettings


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("images", nargs="+", help="Original paper pages in reading order")
    parser.add_argument("--subject", default="Math")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    comparison, runs = {}, {}
    for route in ROUTES:
        result = OCRService.recognize(
            image_paths=args.images, subject=args.subject, engine="aliyun", split_questions=True,
            runtime_settings=RuntimeSettings(paper_provider=route),
        )
        runs[route] = {key: result.get(key) for key in ("success", "failed_pages", "failure_hint")}
        for question in result.get("questions", []):
            page = question["page_index"] + 1
            number = int(question["number"])
            match = comparison.setdefault((page, number), {})
            match[route] = {key: question.get(key) for key in (
                "page_region", "crop_path", "content", "options", "handwriting_text", "review_reason",
            )}
    report = {"runs": runs, "questions": [
        {"page": page, "number": number, **results}
        for (page, number), results in sorted(comparison.items())
    ]}
    with args.output.open("x", encoding="utf-8") as output:
        json.dump(report, output, ensure_ascii=False, indent=2)
    return 0 if all(run["success"] and not run["failed_pages"] for run in runs.values()) else 1


if __name__ == "__main__":
    raise SystemExit(main())
