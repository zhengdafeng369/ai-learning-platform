-- 作业批改进度字段：实时跟踪已处理页数和总页数
-- 用于前端显示批改进度（"已批改 X / 共 Y 页"），以及失败时保留已处理进度
ALTER TABLE t_practice
    ADD COLUMN processed_pages INT DEFAULT 0 COMMENT '已处理页数（OCR 实时更新）' AFTER failed_pages,
    ADD COLUMN total_pages INT DEFAULT 0 COMMENT '总页数（任务开始时确定）' AFTER processed_pages;
