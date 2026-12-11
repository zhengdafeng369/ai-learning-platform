-- Platform-only defaults. This migration does not modify prices, orders or issued entitlements.
CREATE TABLE IF NOT EXISTS t_billing_defaults (
    id TINYINT PRIMARY KEY,
    general_published TINYINT NOT NULL DEFAULT 0,
    discount_percent INT NOT NULL DEFAULT 5,
    rebate_percent INT NOT NULL DEFAULT 15,
    deep_50_price DECIMAL(12,2) NOT NULL DEFAULT 65.00,
    deep_200_price DECIMAL(12,2) NOT NULL DEFAULT 60.00,
    deep_500_price DECIMAL(12,2) NOT NULL DEFAULT 55.00
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
