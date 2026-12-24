"""Same-pixel recovery helpers used by the Volcano OCR pipeline."""
from app.service.ocr.question_blocks import is_choice


def crop_batches(crops):
    """Keep original pixels and bound the height of a composite where possible."""
    batch, height = [], 0
    for number, pixels in crops:
        tile_height = pixels.shape[0] + 48
        if batch and (len(batch) == 4 or height + tile_height > 3600):
            yield batch
            batch, height = [], 0
        batch.append((number, pixels))
        height += tile_height
    if batch:
        yield batch


def question_needs_vision(question, handwriting):
    """Whether the question still needs DeepSeek vision transcription."""
    review = question.get("review_reason") or ""
    has_answer = bool((question.get("student_answer") or question.get("handwriting_text") or "").strip())
    return (not (question.get("content") or "").strip()
            or bool(review)
            or bool(handwriting and (question.get("answer_unconfirmed")
                     or question.get("handwriting_status") in ("unknown", "unreadable")
                     or not has_answer and (question.get("handwriting_status") != "blank"
                                            or is_choice(question)))))
