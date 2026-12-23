-- 学生端可用三级开关：A 全局（GLOBAL/1）、B 机构（TENANT/机构ID）、C 学生（STUDENT/学生账号ID）
-- 按 scope_type + scope_id 单行 upsert，无记录一律视为关闭
CREATE TABLE IF NOT EXISTS t_student_access_rule (
    scope_type VARCHAR(16) NOT NULL COMMENT 'GLOBAL / TENANT / STUDENT',
    scope_id BIGINT NOT NULL COMMENT 'GLOBAL 固定 1，TENANT=机构ID，STUDENT=学生账号ID',
    enabled TINYINT(1) NOT NULL DEFAULT 0,
    updated_by BIGINT,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (scope_type, scope_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学生端可用开关';

-- 上一版单表总开关已被本表取代
DROP TABLE IF EXISTS t_student_runtime_settings;
