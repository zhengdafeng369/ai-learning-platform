UPDATE t_user
SET role = 'SUPER_ADMIN'
WHERE user_name = 'admin' AND user_type = 'SAAS_ADMIN'
  AND role = 'ADMIN' AND (tenant_id IS NULL OR tenant_id = 0) AND deleted = 0;
