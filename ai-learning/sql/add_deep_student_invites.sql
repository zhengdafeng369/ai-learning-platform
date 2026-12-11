-- 只为已有深度合作的机构补发邀请码，保留已发放的号码。
UPDATE t_institution_cooperation
SET invite_code = HEX(RANDOM_BYTES(6))
WHERE mode = 'DEEP' AND (invite_code IS NULL OR TRIM(invite_code) = '');
