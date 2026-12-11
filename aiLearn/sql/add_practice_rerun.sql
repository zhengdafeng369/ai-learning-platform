-- Existing installations: run once on the shared Java/Python database.
ALTER TABLE t_practice
    ADD COLUMN rerun_question_id BIGINT NULL COMMENT '待重新批改的题目 ID，NULL 表示整卷';
