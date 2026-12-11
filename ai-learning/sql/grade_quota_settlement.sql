-- Run with Java and Python workers stopped before deploying both updated services.
CREATE OR REPLACE VIEW v_practice_grading_chargeable AS
SELECT p.id AS practice_id
FROM t_practice p
JOIN t_practice_grading_source s ON s.id=(
    SELECT MAX(latest.id) FROM t_practice_grading_source latest
    WHERE latest.practice_id=p.id AND latest.source_kind='full_ocr'
)
WHERE p.status=2 AND COALESCE(p.deleted,0)=0 AND COALESCE(p.failed_pages,'') IN ('','[]')
  AND JSON_CONTAINS(JSON_EXTRACT(s.details,'$.reference_completion[*].missing_questions_unverified'), 'false')=1
  AND JSON_SEARCH(s.details,'one','page_failed',NULL,'$.reference_completion[*].result') IS NULL
  AND EXISTS (SELECT 1 FROM t_question q WHERE q.exam_activity_id=p.id AND q.deleted=0)
  AND NOT EXISTS (
    SELECT 1 FROM t_question q LEFT JOIN t_student_answer a
      ON a.question_id=q.id AND a.exam_activity_id=p.id AND a.student_code=p.student_code
    WHERE q.exam_activity_id=p.id AND q.deleted=0
      AND (a.grade_status IS NULL OR a.grade_status NOT IN ('correct','wrong','blank'))
  )
  AND (p.total_score IS NULL OR p.total_score=(
    SELECT CASE WHEN COUNT(*)=COUNT(q.score) THEN SUM(q.score) END
    FROM t_question q WHERE q.exam_activity_id=p.id AND q.deleted=0
  ));

UPDATE t_package_usage u LEFT JOIN t_practice p ON p.id=u.practice_id
SET u.state='RELEASED'
WHERE u.feature='GRADING' AND u.state='RESERVED'
  AND (p.id IS NULL OR COALESCE(p.deleted,0)<>0 OR p.status IS NULL OR p.status NOT IN (0,1));
