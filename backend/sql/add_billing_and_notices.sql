CREATE TABLE IF NOT EXISTS t_access_policy (
    scope_id BIGINT NOT NULL,
    audience VARCHAR(20) NOT NULL,
    payment_required BOOLEAN NOT NULL,
    trial_days INT NOT NULL,
    price DECIMAL(12,2) NOT NULL,
    discount_percent INT NOT NULL DEFAULT 100,
    PRIMARY KEY (scope_id, audience)
);

CREATE TABLE IF NOT EXISTS t_access_exemption (
    audience VARCHAR(20) NOT NULL,
    target_id BIGINT NOT NULL,
    PRIMARY KEY (audience, target_id)
);

CREATE TABLE IF NOT EXISTS t_access_payment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    audience VARCHAR(20) NOT NULL,
    target_id BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    valid_from DATE NOT NULL,
    valid_until DATE NOT NULL,
    reference VARCHAR(100) NOT NULL,
    recorded_by BIGINT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uq_access_payment_reference (audience, target_id, reference),
    KEY idx_access_payment (audience, target_id, valid_until)
);

CREATE TABLE IF NOT EXISTS t_system_notice (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    scope_id BIGINT NOT NULL,
    audience VARCHAR(20) NOT NULL,
    title VARCHAR(100) NOT NULL,
    body TEXT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS t_system_notice_read (
    notice_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    read_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (notice_id, user_id)
);
