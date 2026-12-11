-- Index the predicates used by grading, original page reads and the backfill.
SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
      AND table_name='t_question' AND index_name='idx_question_practice_live_no'
), 'SELECT 1', 'CREATE INDEX idx_question_practice_live_no ON t_question(exam_activity_id, deleted, question_no)');
PREPARE migration_stmt FROM @ddl;
EXECUTE migration_stmt;
DEALLOCATE PREPARE migration_stmt;

SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
      AND table_name='t_student_answer' AND index_name='idx_answer_practice_student_question'
), 'SELECT 1', 'CREATE INDEX idx_answer_practice_student_question ON t_student_answer(exam_activity_id, student_code, question_id)');
PREPARE migration_stmt FROM @ddl;
EXECUTE migration_stmt;
DEALLOCATE PREPARE migration_stmt;

SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
      AND table_name='t_practice_image' AND index_name='idx_image_practice_order'
), 'SELECT 1', 'CREATE INDEX idx_image_practice_order ON t_practice_image(practice_id, image_type, sort_order)');
PREPARE migration_stmt FROM @ddl;
EXECUTE migration_stmt;
DEALLOCATE PREPARE migration_stmt;
