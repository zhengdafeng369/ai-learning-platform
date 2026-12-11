SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 't_question' AND column_name = 'cognitive_complexity'
), 'SELECT 1', 'ALTER TABLE t_question ADD COLUMN cognitive_complexity TINYINT NULL COMMENT ''1 direct, 2 transformation, 3 extension''');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
