CREATE TABLE IF NOT EXISTS t_token_usage (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  practice_id BIGINT NOT NULL,
  stage VARCHAR(32) NOT NULL,
  model VARCHAR(64) NOT NULL DEFAULT '',
  prompt_tokens INT NOT NULL DEFAULT 0,
  completion_tokens INT NOT NULL DEFAULT 0,
  total_tokens INT NOT NULL DEFAULT 0,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_practice (practice_id),
  KEY idx_create_time (create_time)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS t_ai_cost_operation (
  id CHAR(36) PRIMARY KEY,
  kind VARCHAR(32) NOT NULL,
  actor_id BIGINT NOT NULL,
  tenant_id BIGINT NULL,
  reference_id VARCHAR(64) NULL,
  title VARCHAR(255) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'RUNNING',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  KEY idx_ai_cost_kind_time (kind, created_at)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS t_ai_cost_call (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  operation_id CHAR(36) NOT NULL,
  model VARCHAR(128) NOT NULL,
  input_tokens BIGINT NULL,
  output_tokens BIGINT NULL,
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  KEY idx_ai_cost_operation (operation_id)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS t_ai_cost_rate (
  model VARCHAR(128) PRIMARY KEY,
  input_per_million DECIMAL(14,6) NULL,
  output_per_million DECIMAL(14,6) NULL,
  per_call DECIMAL(14,6) NULL
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
