CREATE TABLE IF NOT EXISTS t_institution_ai_usage (
    tenant_id BIGINT NOT NULL,
    usage_month DATE NOT NULL,
    request_count BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, usage_month)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
