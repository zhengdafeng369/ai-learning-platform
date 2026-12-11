CREATE TABLE IF NOT EXISTS t_teacher_availability (
    tenant_id BIGINT NOT NULL,
    teacher_id BIGINT NOT NULL,
    week_day TINYINT NOT NULL,
    start_time TIME NOT NULL,
    end_time TIME NOT NULL,
    PRIMARY KEY (tenant_id, teacher_id, week_day, start_time)
);
