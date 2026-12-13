package com.ai.learning.framework.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "aes.migrate-legacy", havingValue = "true")
public class IdCardMigration implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(IdCardMigration.class);
    private final JdbcTemplate db;

    public IdCardMigration(JdbcTemplate db, AesUtil crypto) {
        this.db = db;
    }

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
