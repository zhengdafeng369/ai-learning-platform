-- 旧字段无法区分真实短信与开发模拟，也没有验证时间。旧账号保留原手机号，登录后可补验。
ALTER TABLE t_user
    DROP CHECK ck_user_verified_phone,
    DROP COLUMN verified_phone,
    ADD COLUMN phone_verified_at DATETIME(6) NULL;
ALTER TABLE t_cooperation_application
    DROP COLUMN phone_verified,
    ADD COLUMN phone_verified_at DATETIME(6) NULL;

-- 常规资料编辑改了手机号时，清除归属于旧号码的验证时间。
CREATE TRIGGER trg_user_clear_stale_phone_verification
BEFORE UPDATE ON t_user FOR EACH ROW
SET NEW.phone_verified_at = IF(
    NEW.phone IS NULL OR (NOT (NEW.phone <=> OLD.phone) AND (NEW.phone_verified_at <=> OLD.phone_verified_at)),
    NULL, NEW.phone_verified_at
);
