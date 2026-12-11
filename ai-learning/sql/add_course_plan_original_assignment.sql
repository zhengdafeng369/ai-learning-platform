ALTER TABLE t_course_schedule
    ADD COLUMN original_plan_date DATE NULL,
    ADD COLUMN original_start_time VARCHAR(32) NULL,
    ADD COLUMN original_end_time VARCHAR(32) NULL,
    ADD COLUMN original_teacher_id BIGINT NULL,
    ADD COLUMN legacy_adjustment BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE t_course_schedule
SET legacy_adjustment = TRUE
WHERE operate_type = 'RESCHEDULE' AND original_start_time IS NULL;
