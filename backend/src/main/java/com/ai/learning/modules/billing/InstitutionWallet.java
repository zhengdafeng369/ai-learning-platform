package com.ai.learning.modules.billing;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 机构钱包：维护 {@code t_institution_wallet} 余额与 {@code t_institution_wallet_entry} 流水。
 * <p>
 * 充值用 {@code ON DUPLICATE KEY UPDATE balance=balance+?} 累加；扣减走
 * {@code UPDATE ... WHERE tenant_id=? AND balance>=?}，靠行级条件更新做原子扣减，
 * 受影响行数不为 1 即视为余额不足并抛业务异常，由上层事务回滚。
 * 改动这里时不要改成「先查余额再更新」，那会在并发下透支。
 */
@Component
@RequiredArgsConstructor
class InstitutionWallet {
    private final JdbcTemplate db;

    /** 流水条目：movement 为 TOPUP（充值）或 STUDENT（学生开通扣减，金额为负）。 */
    public record Entry(String id, String movement, BigDecimal amount, String reference, LocalDateTime createdAt) {}

    /**
     * 读取机构钱包余额。
     *
     * @param tenant 机构 ID
     * @return 余额；尚未开户时返回 0
     */
    BigDecimal balance(long tenant) {
        return db.queryForList("SELECT balance FROM t_institution_wallet WHERE tenant_id=?", BigDecimal.class, tenant)
                .stream().findFirst().orElse(BigDecimal.ZERO);
    }

    List<Entry> entries(long tenant) {
        return db.query("""
                SELECT id,movement,amount,reference,created_at FROM t_institution_wallet_entry
                WHERE tenant_id=? ORDER BY id DESC LIMIT 100
                """, (rs, n) -> new Entry(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getString(4),
                rs.getObject(5, LocalDateTime.class)), tenant);
    }

    void credit(long tenant, BigDecimal amount, String reference) {
        db.update("""
                INSERT INTO t_institution_wallet (tenant_id,balance) VALUES (?,?)
                ON DUPLICATE KEY UPDATE balance=balance+VALUES(balance)
                """, tenant, amount);
        record(tenant, "TOPUP", amount, reference);
    }

    void debitForStudent(long tenant, long student, BigDecimal amount, String reference) {
        if (tenant <= 0 || db.queryForObject("""
                SELECT COUNT(*) FROM t_user u JOIN t_tenant t ON t.id=u.tenant_id AND t.deleted=0
                WHERE u.id=? AND u.tenant_id=? AND u.role='STUDENT'
                  AND (u.user_type IS NULL OR LEFT(u.user_type,12)<>'INDEPENDENT_')
                """, Long.class, student, tenant) == 0) return;
        int updated = db.update("""
                UPDATE t_institution_wallet SET balance=balance-? WHERE tenant_id=? AND balance>=?
                """, amount, tenant, amount);
        if (updated != 1) throw new BusinessException("机构余额不足，请先到「机构充值与续费」充值，申请仍待审核");
        record(tenant, "STUDENT", amount.negate(), reference);
    }

    private void record(long tenant, String movement, BigDecimal amount, String reference) {
        db.update("""
                INSERT INTO t_institution_wallet_entry (tenant_id,movement,amount,reference) VALUES (?,?,?,?)
                """, tenant, movement, amount, reference);
    }
}
