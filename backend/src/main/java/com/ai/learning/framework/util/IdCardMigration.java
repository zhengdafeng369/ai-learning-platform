package com.ai.learning.framework.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 身份证密文一次性迁移任务：把 {@code t_user.id_card} 中历史 ECB 密文重加密为 v2 格式。
 * <p>
 * 仅在配置 {@code aes.migrate-legacy=true} 时注册，启动后立即执行一次，迁移完成后应把开关关掉，
 * 否则每次启动都会全表扫描一遍。
 * <p>
 * 实现要点：按 id 游标分批读 250 行避免大事务；更新时用 {@code BINARY id_card = BINARY ?} 比对读到时的旧值，
 * 只有旧值未被并发改动才覆盖，从而在不加锁的情况下保证一致；无法解密的历史记录不中断任务，
 * 只累计计数并输出可人工核对的标识（不打印身份证明文）。
 */
@Component
@ConditionalOnProperty(name = "aes.migrate-legacy", havingValue = "true")
public class IdCardMigration implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(IdCardMigration.class);
    private final JdbcTemplate db;

    public IdCardMigration(JdbcTemplate db, AesUtil crypto) {
        this.db = db;
    }

    /**
     * 应用启动后执行一次全量迁移：按 id 游标分批把历史 ECB 密文身份证重加密为 v2 格式。
     * <p>
     * 副作用：会写库更新 {@code t_user.id_card}，并对每个批次做条件更新；无法解密的历史记录只计数跳过，
     * 不中断任务。迁移完成后应关闭 {@code aes.migrate-legacy}，否则每次启动都会全表扫描一遍。
     *
     * @param args 启动参数，本任务不使用
     */
    @Override
    public void run(ApplicationArguments args) {
        long after = 0;
        long migrated = 0;
        long unreadable = 0;
        long changed = 0;
        while (true) {
            var batch = db.query("""
                    SELECT id,id_card FROM t_user WHERE id>? AND id_card IS NOT NULL
                      AND id_card<>'' AND id_card NOT LIKE 'v2:%' ORDER BY id LIMIT 250
                    """, (rs, row) -> new OldCard(rs.getLong(1), rs.getString(2)), after);
            if (batch.isEmpty()) break;
            for (var row : batch) {
                after = row.id();
                String plain;
                try {
                    plain = AesUtil.decrypt(row.value());
                } catch (IllegalStateException error) {
                    unreadable++;
                    String reference = AesUtil.lookupPrefix("migration-row:" + row.id()).substring(3, 15);
                    LOG.warn("身份证历史密文无法读取，记录已跳过，核对标识={}", reference);
                    continue;
                }
                int count = db.update("UPDATE t_user SET id_card=? WHERE id=? AND BINARY id_card=BINARY ?",
                        AesUtil.encrypt(plain), row.id(), row.value());
                migrated += count;
                changed += 1 - count;
            }
        }
        LOG.info("身份证迁移结束，已迁移={}，无法解密={}，并发变更={}", migrated, unreadable, changed);
    }

    private record OldCard(long id, String value) {}
}
