CREATE TABLE IF NOT EXISTS t_ai_runtime_settings (
    id TINYINT NOT NULL PRIMARY KEY,
    paper_provider VARCHAR(16) NOT NULL DEFAULT 'volcengine',
    handwriting_provider VARCHAR(16) NOT NULL DEFAULT 'volcengine',
    figure_mode VARCHAR(16) NOT NULL DEFAULT 'volcengine',
    answer_match_ai BOOLEAN NOT NULL DEFAULT TRUE,
    vision_fallback BOOLEAN NOT NULL DEFAULT TRUE,
    revision BIGINT NOT NULL DEFAULT 0,
    updated_by BIGINT NULL,
    updated_at TIMESTAMP NULL
);
-- Earlier local versions created this table before the vision fallback switch.
SET @ai_runtime_upgrade = IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_ai_runtime_settings'
        AND COLUMN_NAME = 'vision_fallback'
), 'SELECT 1', 'ALTER TABLE t_ai_runtime_settings ADD COLUMN vision_fallback BOOLEAN NOT NULL DEFAULT TRUE AFTER answer_match_ai');
PREPARE ai_runtime_upgrade_stmt FROM @ai_runtime_upgrade;
EXECUTE ai_runtime_upgrade_stmt;
DEALLOCATE PREPARE ai_runtime_upgrade_stmt;
INSERT IGNORE INTO t_ai_runtime_settings (id) VALUES (1);

-- OCR 只保留火山引擎链路。
ALTER TABLE t_ai_runtime_settings MODIFY COLUMN paper_provider VARCHAR(16) NOT NULL DEFAULT 'volcengine';
ALTER TABLE t_ai_runtime_settings MODIFY COLUMN handwriting_provider VARCHAR(16) NOT NULL DEFAULT 'volcengine';
ALTER TABLE t_ai_runtime_settings MODIFY COLUMN figure_mode VARCHAR(16) NOT NULL DEFAULT 'volcengine';
UPDATE t_ai_runtime_settings SET paper_provider='volcengine', handwriting_provider='volcengine',
    figure_mode='volcengine', vision_fallback=FALSE WHERE id=1;
