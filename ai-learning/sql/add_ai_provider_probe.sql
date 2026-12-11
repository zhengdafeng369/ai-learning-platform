CREATE TABLE IF NOT EXISTS t_ai_provider_probe (
    operation VARCHAR(50) PRIMARY KEY,
    available BOOLEAN NOT NULL,
    checked_at DATETIME(3) NOT NULL,
    elapsed_ms INT NULL,
    message VARCHAR(300) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
