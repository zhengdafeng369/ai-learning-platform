CREATE TABLE IF NOT EXISTS t_question_recognition_feedback (
    question_id BIGINT NOT NULL PRIMARY KEY,
    practice_id BIGINT NOT NULL,
    version INT NOT NULL DEFAULT 1,
    attempts TINYINT NOT NULL DEFAULT 0,
    pending BOOLEAN NOT NULL DEFAULT FALSE,
    outcome VARCHAR(32) NULL,
    KEY idx_recognition_feedback_practice (practice_id)
);
