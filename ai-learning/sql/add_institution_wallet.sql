CREATE TABLE IF NOT EXISTS t_institution_wallet (
    tenant_id BIGINT PRIMARY KEY,
    balance DECIMAL(14,2) NOT NULL DEFAULT 0,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS t_institution_wallet_entry (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    movement VARCHAR(12) NOT NULL,
    amount DECIMAL(14,2) NOT NULL,
    reference VARCHAR(100) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uq_wallet_reference (reference),
    KEY idx_wallet_tenant (tenant_id, id)
);
