CREATE TABLE IF NOT EXISTS t_practice_manual_grade (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    practice_id BIGINT NOT NULL,
    question_id BIGINT NOT NULL,
    answer_id BIGINT NOT NULL,
    reviewer_id BIGINT NOT NULL,
    previous_answer VARCHAR(1000) NULL,
    previous_reason VARCHAR(500) NULL,
    student_answer VARCHAR(1000) NOT NULL,
    awarded_score DECIMAL(9,2) NOT NULL,
    grade_status VARCHAR(16) NOT NULL,
    review_note VARCHAR(500) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX ix_manual_grade_practice (practice_id, question_id)
);
