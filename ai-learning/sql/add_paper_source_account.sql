CREATE TABLE IF NOT EXISTS t_paper_source_account (
    site_key VARCHAR(32) PRIMARY KEY,
    registration_status VARCHAR(24) NOT NULL,
    updated_by BIGINT NOT NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
