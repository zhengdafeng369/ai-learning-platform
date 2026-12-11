CREATE TABLE IF NOT EXISTS t_teacher_range_settlement (
    tenant_id BIGINT NOT NULL,
    teacher_id BIGINT NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    base_salary DECIMAL(14, 2) NOT NULL,
    course_salary DECIMAL(14, 2) NOT NULL,
    course_count INT NOT NULL,
    preview_key CHAR(64) NOT NULL,
    settled_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tenant_id, teacher_id, end_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS t_teacher_range_settlement_lesson (
    tenant_id BIGINT NOT NULL,
    teacher_id BIGINT NOT NULL,
    end_date DATE NOT NULL,
    schedule_id BIGINT NOT NULL,
    course_date DATE NOT NULL,
    course_name VARCHAR(255) NULL,
    rate DECIMAL(14, 2) NOT NULL,
    PRIMARY KEY (tenant_id, teacher_id, schedule_id),
    KEY idx_settlement (tenant_id, teacher_id, end_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
