CREATE TABLE IF NOT EXISTS t_practice_review (
    user_id BIGINT NOT NULL,
    practice_id BIGINT NOT NULL,
    question_id BIGINT NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    streak INT NOT NULL DEFAULT 0,
    last_reviewed DATE NULL,
    next_review DATE NULL,
    PRIMARY KEY (user_id, practice_id, question_id)
);
