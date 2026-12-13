CREATE TABLE IF NOT EXISTS t_recharge_term (
    scope_id BIGINT NOT NULL,
    audience VARCHAR(20) NOT NULL,
    days INT NOT NULL,
    PRIMARY KEY (scope_id, audience)
);

CREATE TABLE IF NOT EXISTS t_billing_contact (
    scope_id BIGINT PRIMARY KEY,
    name VARCHAR(80) NOT NULL,
    phone VARCHAR(32) NOT NULL,
    email VARCHAR(120) NOT NULL
);
