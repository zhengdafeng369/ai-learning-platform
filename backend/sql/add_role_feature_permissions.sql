CREATE TABLE IF NOT EXISTS t_role_feature_permission (
  role_code VARCHAR(24) NOT NULL,
  feature_code VARCHAR(32) NOT NULL,
  can_read BOOLEAN NOT NULL,
  can_write BOOLEAN NOT NULL,
  updated_by BIGINT NOT NULL,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (role_code,feature_code)
);
