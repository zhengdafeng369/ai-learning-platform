CREATE TABLE IF NOT EXISTS t_cooperation_application (
  id CHAR(36) PRIMARY KEY, tenant_name VARCHAR(100) NOT NULL, phone VARCHAR(20) NOT NULL,
  email VARCHAR(100) NOT NULL, address VARCHAR(255) NOT NULL, admin_name VARCHAR(64) NOT NULL,
  password_hash VARCHAR(100) NOT NULL, intention VARCHAR(12) NOT NULL,
  status VARCHAR(12) NOT NULL DEFAULT 'PENDING', tenant_id BIGINT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP, reviewed_by BIGINT NULL, reviewed_at DATETIME NULL,
  UNIQUE KEY uq_cooperation_admin (admin_name), KEY idx_cooperation_status (status, created_at)
);
CREATE TABLE IF NOT EXISTS t_institution_cooperation (
  tenant_id BIGINT PRIMARY KEY, mode VARCHAR(12) NOT NULL, student_month_price DECIMAL(12,2) NOT NULL DEFAULT 0,
  student_months INT NOT NULL DEFAULT 0, invite_code VARCHAR(24) NULL,
  discount_percent INT NOT NULL DEFAULT 0, rebate_percent INT NOT NULL DEFAULT 0,
  UNIQUE KEY uq_cooperation_invite (invite_code)
);
CREATE TABLE IF NOT EXISTS t_student_month_grant (
  id CHAR(36) PRIMARY KEY, tenant_id BIGINT NOT NULL, student_id BIGINT NOT NULL, months INT NOT NULL,
  valid_from DATE NOT NULL, valid_until DATE NOT NULL, recorded_by BIGINT NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_student_month_grant (student_id, valid_until), KEY idx_grant_tenant (tenant_id,created_at)
);
CREATE TABLE IF NOT EXISTS t_cooperation_order (
  order_id CHAR(36) PRIMARY KEY, kind VARCHAR(16) NOT NULL, months INT NULL,
  referral_tenant BIGINT NULL, discount_percent INT NOT NULL DEFAULT 0, rebate_percent INT NOT NULL DEFAULT 0,
  rebate_amount DECIMAL(12,2) NOT NULL DEFAULT 0, rebate_status VARCHAR(16) NULL,
  rebate_settled_by BIGINT NULL, rebate_settled_at DATETIME NULL,
  KEY idx_cooperation_referral (referral_tenant, rebate_status)
);
