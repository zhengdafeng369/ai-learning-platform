ALTER TABLE t_similar_exercise
    ADD COLUMN generation_source VARCHAR(12) NULL,
    ADD COLUMN question_type VARCHAR(12) NULL,
    ADD COLUMN difficulty TINYINT NULL,
    ADD COLUMN primary_knowledge_id BIGINT NULL,
    ADD COLUMN knowledge_json JSON NULL,
    ADD COLUMN topic_key CHAR(64) NULL,
    ADD COLUMN stem_hash CHAR(64) NULL,
    ADD COLUMN verified BOOLEAN NOT NULL DEFAULT FALSE,
    ADD UNIQUE KEY uq_similar_student_stem (student_id, stem_hash),
    ADD KEY idx_similar_bank (tenant_id, topic_key, question_type, verified, difficulty);
ALTER TABLE t_ai_cost_operation ADD COLUMN generation_source VARCHAR(12) NULL;
