-- Apply before enabling printed score extraction. Existing score values are preserved.
ALTER TABLE t_question MODIFY COLUMN score DECIMAL(5,2) NULL COMMENT '原卷标注分值，无法确认时为 NULL';
ALTER TABLE t_practice MODIFY COLUMN total_score DECIMAL(7,2) NULL COMMENT '原卷题目满分合计';
