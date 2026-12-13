SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='t_practice' AND column_name='grading_claim'
), 'SELECT 1', 'ALTER TABLE t_practice ADD COLUMN grading_claim CHAR(32) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='t_practice' AND column_name='grading_heartbeat_at'
), 'SELECT 1', 'ALTER TABLE t_practice ADD COLUMN grading_heartbeat_at DATETIME NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
