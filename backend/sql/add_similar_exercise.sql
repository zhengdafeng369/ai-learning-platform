CREATE TABLE IF NOT EXISTS t_similar_exercise (
    id CHAR(36) PRIMARY KEY,
    student_id BIGINT NOT NULL,
    tenant_id BIGINT NULL,
    practice_id BIGINT NOT NULL,
    question_id BIGINT NOT NULL,
    exercise_json TEXT NOT NULL,
    submitted_answer VARCHAR(80) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_similar_student (student_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
