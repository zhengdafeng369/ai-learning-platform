"""Local grading and the shared outcome for unresolved questions."""

from app.service.ocr.choice_answers import CHOICE_TYPES, compare_choice, printed_text, selected_contents

REVIEW = "暂未获得可确认的标准答案或判分依据，得分待定"


def uniform_question(question):
    """Keep one contract for OCR, local reuse and browser review."""
    result = {
        "content": "", "type": "未知", "options": [], "student_answer": "",
        "standard_answer": "", "score": None, "student_score": None,
        "grade_status": "ungraded", "solution_steps": [], "knowledge_points": [],
        "error_reason": "", "feedback": "", **question,
    }
    result["student_answer"] = result["student_answer"] or result.get("handwriting_text") or ""
    if result.get("review_reason") and not result["error_reason"]:
        result["error_reason"] = result["review_reason"]
    result.setdefault("grading_source", "unverified" if result["grade_status"] == "ungraded" else "local")
    if result["type"] in CHOICE_TYPES:
        for key in ("student_answer", "standard_answer"):
            identity = selected_contents(result[key], result["options"], result["type"] == "多选题")
            result[f"{key}_contents"] = sorted(identity) if identity else []
    return result


class LocalGradingService:
    def correct_paper(self, questions, subject):
        from app.service.ocr.task.grading import local_compare

        results = []
        for question in questions:
            kind = question.get("type")
            answer = question.get("published_answer") or ""
            student = question.get("student_answer") or question.get("handwriting_text") or ""
            reason = question.get("review_reason")
            status = "ungraded"
            if not reason and not student and question.get("confirmed_blank"):
                status = "blank"
            elif not reason and answer:
                if kind in CHOICE_TYPES:
                    status = compare_choice(student, answer, question.get("options"), kind == "多选题")
                elif kind in ("判断题", "填空题", "填空"):
                    status = local_compare(student, answer, kind)
                else:
                    status = self.compare_written(kind, answer, student)["status"]
            if question.get("answer_unconfirmed"):
                status, reason = "ungraded", "未能确认答题卡作答，得分待定"
            if status == "ungraded":
                reason = reason or REVIEW
            if status == "wrong":
                reason = "作答与标准答案不同"
            results.append(uniform_question({
                **question, "standard_answer": answer, "grade_status": status,
                "is_correct": {"correct": True, "wrong": False}.get(status),
                "student_score": None, "solution_steps": [], "knowledge_points": [],
                "error_reason": reason or "", "feedback": reason or "",
                "grading_source": "local" if status != "ungraded" else "unverified",
            }))
        return results

    @staticmethod
    def compare_written(kind, standard, student, **_):
        if not standard:
            return {"status": "ungraded", "reason": REVIEW}
        if not student:
            return {"status": "blank", "reason": ""}
        if printed_text(student) == printed_text(standard):
            return {"status": "correct", "reason": ""}
        return {"status": "ungraded", "reason": REVIEW}


def missing_printed_questions(by_number, rules):
    """Queue unlocated questions only when the printed section gives a count."""
    known = sorted(map(int, by_number))
    missing = set()
    for first, count, _, _ in rules:
        if first > 0 and count and 0 < count <= 100 and first + count <= 1000:
            missing.update(range(first, first + count))
    for number in sorted(missing.difference(known)):
        previous = max((item for item in known if item < number), default=None)
        following = min((item for item in known if item > number), default=None)
        neighbor = by_number[str(previous if previous is not None else following)]
        page = neighbor["page_index"]
        yield {"number": str(number), "original_number": str(number), "content": "", "options": [],
               "type": "未知", "page_index": page, "page_region": None, "crop_path": None,
               "global_id": f"volcengine_unlocated_q{number}", "handwriting_text": "",
               "review_reason": "原卷中该题尚未可靠定位，得分待定"}
