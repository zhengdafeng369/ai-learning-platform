CREATE TABLE IF NOT EXISTS t_teacher_settlement_lesson (
    tenant_id BIGINT NOT NULL,
    teacher_id BIGINT NOT NULL,
    month_start DATE NOT NULL,
    schedule_id BIGINT NOT NULL,
    course_date DATE NOT NULL,
    course_name VARCHAR(255) NULL,
    rate DECIMAL(14, 2) NOT NULL,
    PRIMARY KEY (tenant_id, teacher_id, month_start, schedule_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
