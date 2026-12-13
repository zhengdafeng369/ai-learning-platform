CREATE TABLE IF NOT EXISTS t_similar_written_review (
    exercise_id CHAR(36) PRIMARY KEY,
    graded_practice_id BIGINT NOT NULL UNIQUE,
    source_practice_id BIGINT NOT NULL,
    source_question_id BIGINT NOT NULL,
    source_title VARCHAR(200) NOT NULL,
    source_question_no INT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
