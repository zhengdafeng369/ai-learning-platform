CREATE TABLE IF NOT EXISTS t_practice_reuse_index (
    question_id BIGINT PRIMARY KEY,
    practice_id BIGINT NOT NULL,
    scope_key VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    paper_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    question_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    question_position INT NOT NULL,
    KEY idx_reuse_practice (practice_id),
    KEY idx_reuse_paper (scope_key, paper_hash),
    KEY idx_reuse_question (scope_key, question_hash)
);
CREATE TABLE IF NOT EXISTS t_practice_grading_usage (
    practice_id BIGINT PRIMARY KEY,
    same_paper BOOLEAN NOT NULL,
    reused_questions INT NOT NULL,
    local_questions INT NOT NULL,
    ai_questions INT NOT NULL
);
CREATE TABLE IF NOT EXISTS t_practice_paper_ocr_cache (
    practice_id BIGINT PRIMARY KEY,
    scope_key VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    paper_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    subject VARCHAR(64) NOT NULL,
    paper_json MEDIUMTEXT NOT NULL,
    KEY idx_paper_ocr_cache (scope_key, paper_hash, subject)
);
