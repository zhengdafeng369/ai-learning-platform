SET @ocr_fallback_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_ai_runtime_settings' AND COLUMN_NAME = 'baidu_anchor_fallback'
), 'SELECT 1', 'ALTER TABLE t_ai_runtime_settings ADD COLUMN baidu_anchor_fallback BOOLEAN NOT NULL DEFAULT FALSE AFTER vision_fallback');
PREPARE ocr_fallback_stmt FROM @ocr_fallback_ddl;
EXECUTE ocr_fallback_stmt;
DEALLOCATE PREPARE ocr_fallback_stmt;
SET @ocr_fallback_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_ai_runtime_settings' AND COLUMN_NAME = 'baidu_handwriting_check'
), 'SELECT 1', 'ALTER TABLE t_ai_runtime_settings ADD COLUMN baidu_handwriting_check BOOLEAN NOT NULL DEFAULT FALSE AFTER baidu_anchor_fallback');
PREPARE ocr_fallback_stmt FROM @ocr_fallback_ddl;
EXECUTE ocr_fallback_stmt;
DEALLOCATE PREPARE ocr_fallback_stmt;
