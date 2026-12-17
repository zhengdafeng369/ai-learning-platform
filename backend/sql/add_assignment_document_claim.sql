-- 布置作业：区分组卷/文档来源，并记录学生认领
-- 执行顺序：报告发布前先执行本文件，再发布后端与前端。

ALTER TABLE t_class_paper_assignment
    ADD COLUMN source_type VARCHAR(16) NOT NULL DEFAULT 'assembled' COMMENT '来源：assembled=组卷，document=上传文档' AFTER draft,
    ADD COLUMN source_file VARCHAR(255) NULL COMMENT '上传的原始 PDF/Word 文件名' AFTER source_type;

ALTER TABLE t_class_paper_submission
    ADD COLUMN claimed_at DATETIME NULL COMMENT '学生认领时间，未认领为空' AFTER student_name;
