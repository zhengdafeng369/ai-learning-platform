CREATE TABLE IF NOT EXISTS t_study_review_attempt (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    student_id BIGINT NOT NULL,
    tenant_id BIGINT NULL,
    practice_id BIGINT NOT NULL,
    question_id BIGINT NOT NULL,
    topic TEXT NOT NULL,
    topic_hash BINARY(32) NOT NULL,
    review_day DATE NOT NULL,
    reviewed_at DATETIME NOT NULL,
    correct BOOLEAN NOT NULL,
    variant VARCHAR(500) NULL,
    answer VARCHAR(500) NULL,
    UNIQUE KEY uq_study_review_day (student_id, topic_hash, review_day),
    KEY ix_study_review_scope (tenant_id, student_id, review_day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
