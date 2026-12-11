-- Append-only provenance for new grading operations. Existing results need no backfill.
CREATE TABLE IF NOT EXISTS t_practice_grading_source (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    practice_id BIGINT NOT NULL,
    question_id BIGINT NULL,
    source_kind VARCHAR(24) NOT NULL,
    paper_provider VARCHAR(16) NULL,
    handwriting_provider VARCHAR(16) NULL,
    figure_mode VARCHAR(16) NULL,
    settings_revision BIGINT NULL,
    details JSON NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX ix_practice_grading_source (practice_id, id)
);
