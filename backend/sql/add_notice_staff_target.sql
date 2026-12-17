-- 作业通知精确到人：
-- 1) 班级作业通知需要一条通知挂多名学生，原主键 (notice_id) 只允许一个目标，改为联合主键。
-- 2) 新增老师目标表，学生交卷只提醒该作业的任课老师。

ALTER TABLE t_class_paper_notice_target
    DROP PRIMARY KEY,
    ADD PRIMARY KEY (notice_id, student_id);

CREATE TABLE IF NOT EXISTS t_system_notice_staff_target (
    notice_id BIGINT NOT NULL,
    user_id   BIGINT NOT NULL,
    PRIMARY KEY (notice_id, user_id)
) COMMENT '站内通知的教职工目标：有目标行时仅这些账号可见';
