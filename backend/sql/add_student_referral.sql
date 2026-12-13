-- 推荐归属独立于账号租户，避免改变学生数据权限和已有会员。
CREATE TABLE IF NOT EXISTS t_student_referral (
    student_id BIGINT NOT NULL PRIMARY KEY,
    referral_tenant BIGINT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_student_referral_tenant (referral_tenant, student_id)
);

-- 保留已有邀请码，只补齐已确认的一般合作机构。
UPDATE t_institution_cooperation
SET invite_code = HEX(RANDOM_BYTES(6))
WHERE mode = 'GENERAL' AND (invite_code IS NULL OR TRIM(invite_code) = '');
