CREATE TABLE IF NOT EXISTS t_teacher_monthly_settlement (
    tenant_id BIGINT NOT NULL,
    teacher_id BIGINT NOT NULL,
    month_start DATE NOT NULL,
    course_count INT NOT NULL,
    base_salary DECIMAL(14, 2) NOT NULL,
    course_salary DECIMAL(14, 2) NOT NULL,
    settled_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tenant_id, teacher_id, month_start)
);
