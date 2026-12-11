CREATE TABLE IF NOT EXISTS t_dashboard_login_day (
    user_id BIGINT NOT NULL,
    login_day DATE NOT NULL,
    tenant_id BIGINT NULL,
    first_login_at DATETIME NOT NULL,
    PRIMARY KEY (user_id, login_day),
    KEY idx_dashboard_login_day (login_day, tenant_id)
);

INSERT IGNORE INTO t_dashboard_login_day (user_id, login_day, tenant_id, first_login_at)
VALUES (0, '1970-01-01', NULL, UTC_TIMESTAMP() + INTERVAL 8 HOUR);

INSERT IGNORE INTO t_dashboard_login_day (user_id, login_day, tenant_id, first_login_at)
SELECT id, DATE(last_login_time), tenant_id, last_login_time
FROM t_user
WHERE deleted = 0 AND last_login_time IS NOT NULL;
