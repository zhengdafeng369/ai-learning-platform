-- 写入不可由客户端指定的创建来源。NULL 表示历史记录未能核实来源。
ALTER TABLE t_user ADD COLUMN registration_source VARCHAR(32) NULL COMMENT '账号注册来源';
ALTER TABLE t_tenant ADD COLUMN registration_source VARCHAR(32) NULL COMMENT '机构注册来源';

-- 只回填有已审核申请作为证据的机构和对应管理员。
UPDATE t_tenant t
JOIN t_cooperation_application a ON a.tenant_id = t.id AND a.status = 'APPROVED'
SET t.registration_source = 'INSTITUTION_APPLICATION'
WHERE t.registration_source IS NULL;

UPDATE t_user u
JOIN t_cooperation_application a
  ON a.tenant_id = u.tenant_id AND a.phone = u.phone AND a.status = 'APPROVED'
SET u.registration_source = 'INSTITUTION_APPLICATION'
WHERE u.registration_source IS NULL AND u.role IN ('ADMIN', 'INSTITUTION_ADMIN');
