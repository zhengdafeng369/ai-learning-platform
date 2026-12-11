CREATE TABLE IF NOT EXISTS t_access_trial_grant (
    audience VARCHAR(24) NOT NULL,
    target_id BIGINT NOT NULL,
    expires_at DATETIME NOT NULL,
    PRIMARY KEY (audience, target_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
