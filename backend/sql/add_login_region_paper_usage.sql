CREATE TABLE IF NOT EXISTS t_login_region_day (
    user_id BIGINT NOT NULL,
    login_day DATE NOT NULL,
    region VARCHAR(24) NOT NULL,
    tenant_id BIGINT NOT NULL DEFAULT 0,
    last_login_at DATETIME NOT NULL,
    PRIMARY KEY (user_id, login_day, region, tenant_id),
    KEY idx_login_region_tenant (tenant_id, login_day, region, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS t_paper_grading_usage (
    practice_id BIGINT NOT NULL,
    paper_key VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    question_count INT UNSIGNED NOT NULL,
    judged_count INT UNSIGNED NOT NULL,
    missing_pages INT UNSIGNED NOT NULL,
    completed_at DATETIME NOT NULL,
    PRIMARY KEY (practice_id),
    KEY idx_paper_grading_usage_key (paper_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE OR REPLACE VIEW v_paper_grading_usage AS
SELECT paper_key, COUNT(*) AS graded_practices, SUM(judged_count) AS judged_questions,
       SUM(question_count) AS detected_questions, SUM(missing_pages) AS missing_pages,
       MAX(completed_at) AS last_graded_at
FROM t_paper_grading_usage GROUP BY paper_key;
