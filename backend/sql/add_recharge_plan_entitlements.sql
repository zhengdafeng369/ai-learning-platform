ALTER TABLE t_recharge_publication ADD COLUMN benefits_json JSON NULL;
ALTER TABLE t_recharge_order ADD COLUMN package_json JSON NULL;
ALTER TABLE t_access_payment ADD COLUMN package_json JSON NULL;
CREATE TABLE IF NOT EXISTS t_package_usage (
    id CHAR(36) PRIMARY KEY,
    payment_id BIGINT NOT NULL,
    feature VARCHAR(24) NOT NULL,
    period_start DATE NOT NULL,
    practice_id BIGINT NULL,
    state VARCHAR(12) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_package_usage_practice (practice_id),
    KEY idx_package_usage_period (payment_id, feature, period_start)
);
