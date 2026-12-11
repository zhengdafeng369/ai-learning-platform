-- Null marks legacy numbers that still need proof of control.
-- Once verified, a changed login number and its proof must be written together.
ALTER TABLE t_user
    ADD COLUMN verified_phone VARCHAR(20) NULL,
    ADD CONSTRAINT ck_user_verified_phone CHECK (verified_phone IS NULL OR (phone IS NOT NULL AND verified_phone = phone));
ALTER TABLE t_cooperation_application ADD COLUMN phone_verified BOOLEAN NOT NULL DEFAULT FALSE;
