CREATE TABLE IF NOT EXISTS t_recharge_order (
    id CHAR(36) PRIMARY KEY,
    requester_id BIGINT NOT NULL,
    audience VARCHAR(20) NOT NULL,
    target_id BIGINT NOT NULL,
    scope_id BIGINT NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    days INT NOT NULL,
    reference VARCHAR(100) NOT NULL,
    status VARCHAR(12) NOT NULL DEFAULT 'PENDING',
    reviewed_by BIGINT NULL,
    reviewed_at DATETIME NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uq_recharge_request (requester_id, reference),
    KEY idx_recharge_target (audience, target_id, status),
    KEY idx_recharge_queue (status, scope_id, created_at)
);

CREATE TABLE IF NOT EXISTS t_billing_receipt (
    reference VARCHAR(100) PRIMARY KEY
);
