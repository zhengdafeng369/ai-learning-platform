-- 新增分层题号身份字段（兼容旧 t_question，缺列时才添加）。
SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 't_question' AND column_name = 'question_key'
), 'SELECT 1', 'ALTER TABLE t_question ADD COLUMN question_key VARCHAR(191) NULL COMMENT ''整卷唯一题号键（分层题）''');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 't_question' AND column_name = 'scope_path'
), 'SELECT 1', 'ALTER TABLE t_question ADD COLUMN scope_path JSON NULL COMMENT ''卷面作用域路径''');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 't_question' AND index_name = 'idx_question_activity_key'
), 'SELECT 1', 'CREATE INDEX idx_question_activity_key ON t_question (exam_activity_id, question_key)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
