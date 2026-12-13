-- 先发布使用手机号查询的认证服务，再解除姓名唯一约束。
-- t_user.phone 已有唯一索引，保留原手机号、账号 ID 以及现有记录。
ALTER TABLE t_user DROP INDEX username;

-- 同一个手机号只能有一份待审核申请，驳回后可重新申请。
ALTER TABLE t_cooperation_application
    DROP INDEX uq_cooperation_admin,
    ADD COLUMN pending_phone VARCHAR(20) GENERATED ALWAYS AS
        (CASE WHEN status = 'PENDING' THEN phone ELSE NULL END) STORED,
    ADD UNIQUE INDEX uq_cooperation_pending_phone (pending_phone);
