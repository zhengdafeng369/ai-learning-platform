ALTER TABLE t_course_schedule ADD COLUMN latest_leave_student_ids TEXT NULL
    COMMENT '最近一次请假操作涉及的学生';
