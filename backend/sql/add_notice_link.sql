-- 站内通知增加跳转地址：作业通知点「去查看」直接到对应页面，其它通知留空。
ALTER TABLE t_system_notice
    ADD COLUMN link_url VARCHAR(255) NULL COMMENT '前端路由地址，空表示无跳转' AFTER body;
