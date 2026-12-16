package com.ai.learning.modules.billing;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** 每个入账套餐按生效日发放月额度。并发操作先锁住套餐，再登记占用。 */
@Service
@RequiredArgsConstructor
public class PackageUsage {
    private final JdbcTemplate db;
    private final PlatformTransactionManager transactions;
    public record Balance(PackageBenefits.Feature feature, int limit, long remaining, LocalDate periodStart) {}
    private record Period(long paymentId, LocalDate starts, String benefits) {}

    /**
     * 预占一次批改额度，必须在调用方已开启的事务中执行（MANDATORY）。
     *
     * @param user 用户 ID
     * @param role 角色，只有 STUDENT/TEACHER 会被计数
     * @return 占用记录 ID；无套餐或该功能不限额时返回 null
     */
    @org.springframework.transaction.annotation.Transactional(propagation =
            org.springframework.transaction.annotation.Propagation.MANDATORY)
    public String reserveGrading(long user, String role) {
        requireGradingSettlement();
        return reserve(user, role, PackageBenefits.Feature.GRADING);
    }

    /**
     * 把预占记录绑定到具体练习，绑定后该占用不再受 30 分钟超时回收影响。
     *
     * @param reservation 预占记录 ID，null 时忽略
     * @param practice    练习 ID
     */
    public void attachGrading(String reservation, long practice) {
        if (reservation != null) db.update("UPDATE t_package_usage SET practice_id=? WHERE id=?", practice, reservation);
    }

    /**
     * 为重试的批改补一次占用，用于首次占用已释放或历史练习没有占用记录的场景。
     * <p>
     * 幂等：同一练习已有 RESERVED/DONE 记录时直接返回，不会重复扣额度。
     * 必须在已持有练习行锁的事务中调用（MANDATORY），锁顺序是先套餐后占用记录。
     *
     * @param practice 练习 ID
     */
    @org.springframework.transaction.annotation.Transactional(propagation =
            org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void reserveGradingRetry(long practice) {
        requireGradingSettlement();
        // The caller holds the practice row. Acquire payment before reading reservation locks.
        var owner = db.query("""
                SELECT u.id,u.role FROM t_practice p JOIN t_user u ON u.id=p.user_id AND u.deleted=0
                WHERE p.id=? AND (p.student_code=CAST(u.id AS CHAR) OR p.student_code=u.user_no)
                """, (rs, row) -> new GradingOwner(rs.getLong(1), rs.getString(2)), practice);
        if (owner.isEmpty()) return;
        var submitter = owner.get(0);
        if (!"STUDENT".equals(submitter.role()) && !"TEACHER".equals(submitter.role())) return;
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        var payment = active(submitter.id(), submitter.role(), today, true);
        if (payment == null || payment.benefits() == null) return;
        if (Boolean.TRUE.equals(db.query("""
                SELECT 1 FROM t_package_usage WHERE practice_id=? AND feature='GRADING'
                  AND state IN ('RESERVED','DONE') LIMIT 1 FOR UPDATE
                """, (ResultSetExtractor<Boolean>) java.sql.ResultSet::next, practice))) return;
        attachGrading(reserve(payment, today, PackageBenefits.Feature.GRADING), practice);
    }

    private record GradingOwner(long id, String role) {}

    private void requireGradingSettlement() {
        try {
            db.queryForList("SELECT practice_id FROM v_practice_grading_chargeable LIMIT 0", Long.class);
        } catch (org.springframework.dao.DataAccessException error) {
            throw new BusinessException("批改服务尚未就绪，请稍后重试");
        }
    }

    /**
     * 人工批改完成后的结算：确认占用为 DONE，并回收未使用的残留占用。
     * <p>
     * 只有视图判定为需计费的练习才结算，否则直接返回，避免给免费批改扣额度。
     *
     * @param practice 练习 ID
     */
    public void settleManualGrading(long practice) {
        boolean chargeable;
        try {
            chargeable = Boolean.TRUE.equals(db.query("""
                SELECT 1 FROM v_practice_grading_chargeable WHERE practice_id=?
                """, (ResultSetExtractor<Boolean>) java.sql.ResultSet::next, practice));
        } catch (org.springframework.dao.DataAccessException error) {
            throw new BusinessException("批改服务尚未就绪，请稍后重试");
        }
        if (!chargeable) return;
        reserveGradingRetry(practice);
        var reservation = db.query("""
                SELECT id,state FROM t_package_usage
                WHERE practice_id=? AND feature='GRADING' AND state IN ('RESERVED','DONE')
                ORDER BY (state='DONE') DESC,created_at DESC,id DESC LIMIT 1 FOR UPDATE
                """, (rs, row) -> new GradingReservation(rs.getString("id"), rs.getString("state")), practice)
                .stream().findFirst();
        reservation.filter(row -> "RESERVED".equals(row.state())).ifPresent(row ->
                db.update("UPDATE t_package_usage SET state='DONE' WHERE id=?", row.id()));
        releaseGrading(practice);
    }

    private record GradingReservation(String id, String state) {}

    /**
     * 释放该练习尚未结算的占用（RESERVED → RELEASED），用于批改失败回滚额度。
     *
     * @param practice 练习 ID
     */
    public void releaseGrading(long practice) {
        db.update("""
                UPDATE t_package_usage SET state='RELEASED'
                WHERE practice_id=? AND feature='GRADING' AND state='RESERVED'
                """, practice);
    }

    /**
     * 「先占后结算」的通用执行器：独立事务里先预占额度，再执行业务动作，
     * 业务结果经 successful 判定后决定把占用置为 DONE 还是删除。
     * <p>
     * 预占与业务动作分属两个事务，所以业务失败不会把额度吞掉；
     * 若进程在中间崩溃，未绑定的 RESERVED 记录会在 30 分钟后自然失效（见 countUsed）。
     *
     * @param user       用户 ID
     * @param role       角色
     * @param feature    功能
     * @param action     实际的业务动作
     * @param successful 判定业务结果是否消耗额度
     * @param <T>        业务返回类型
     * @return 业务动作的返回值
     */
    public <T> T use(long user, String role, PackageBenefits.Feature feature, Supplier<T> action, Predicate<T> successful) {
        var tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        String id = tx.execute(status -> reserve(user, role, feature));
        if (id == null) return action.get();
        boolean consumed = false;
        try {
            T result = action.get();
            consumed = successful.test(result);
            return result;
        } finally {
            boolean confirmed = consumed;
            tx.executeWithoutResult(status -> {
                if (confirmed) db.update("UPDATE t_package_usage SET state='DONE' WHERE id=?", id);
                else db.update("DELETE FROM t_package_usage WHERE id=?", id);
            });
        }
    }

    private String reserve(long user, String role, PackageBenefits.Feature feature) {
        if (!"STUDENT".equals(role) && !"TEACHER".equals(role)) return null;
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        var payment = active(user, role, today, true);
        // 旧会员、试用、深度合作开通仍沿用原规则。
        if (payment == null || payment.benefits() == null) return null;
        return reserve(payment, today, feature);
    }

    private String reserve(Period payment, LocalDate today, PackageBenefits.Feature feature) {
        Integer maximum = RechargeCatalog.decodeBenefits(payment.benefits()).limit(feature);
        if (maximum == null) return null;
        if (maximum == 0) throw new BusinessException("当前套餐未开通此功能");
        LocalDate start = monthlyStart(payment.starts(), today);
        long count = countUsed(payment.paymentId(), feature, start, true);
        if (count >= maximum) throw new BusinessException("本期套餐额度已用完");
        String id = UUID.randomUUID().toString();
        db.update("""
                INSERT INTO t_package_usage(id,payment_id,feature,period_start,state) VALUES(?,?,?,?,'RESERVED')
                """, id, payment.paymentId(), feature.name(), start);
        return id;
    }

    /**
     * 判断当前套餐是否开通了某功能。
     *
     * @param user    用户 ID
     * @param role    角色
     * @param feature 功能
     * @return true 已开通、false 额度为 0；null 表示没有套餐或该功能不受套餐限制（按原规则放行）
     */
    public Boolean featureEnabled(long user, String role, PackageBenefits.Feature feature) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        var payment = active(user, role, today, false);
        if (payment == null || payment.benefits() == null) return null;
        Integer maximum = RechargeCatalog.decodeBenefits(payment.benefits()).limit(feature);
        return maximum == null ? null : maximum > 0;
    }

    /**
     * 查询当前计费周期内各功能的额度与剩余量，用于前端展示配额。
     *
     * @param user 用户 ID
     * @param role 角色
     * @return 各功能余额；无套餐时返回空列表
     */
    public java.util.List<Balance> balances(long user, String role) {
        if (!"STUDENT".equals(role) && !"TEACHER".equals(role)) return java.util.List.of();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        var payment = active(user, role, today, false);
        if (payment == null || payment.benefits() == null) return java.util.List.of();
        LocalDate start = monthlyStart(payment.starts(), today);
        return RechargeCatalog.decodeBenefits(payment.benefits()).monthly().entrySet().stream()
                .sorted(java.util.Map.Entry.comparingByKey())
                .map(entry -> new Balance(entry.getKey(), entry.getValue(),
                        Math.max(0, entry.getValue() - countUsed(payment.paymentId(), entry.getKey(), start, false)), start))
                .toList();
    }

    private Period active(long user, String role, LocalDate today, boolean lock) {
        return db.query("""
                SELECT id,valid_from,package_json FROM t_access_payment
                WHERE audience=? AND target_id=? AND valid_from<=? AND valid_until>=?
                ORDER BY valid_from DESC,id DESC LIMIT 1
                """ + (lock ? " FOR UPDATE" : ""),
                (rs, n) -> new Period(rs.getLong(1), rs.getObject(2, LocalDate.class), rs.getString(3)),
                role, user, today, today).stream().findFirst().orElse(null);
    }

    private long countUsed(long paymentId, PackageBenefits.Feature feature, LocalDate start, boolean lock) {
        return db.queryForObject("""
                SELECT COUNT(*) FROM t_package_usage u
                WHERE u.payment_id=? AND u.feature=? AND u.period_start=? AND (
                    u.state='DONE'
                    OR (u.state='RESERVED' AND (u.practice_id IS NOT NULL
                        OR u.created_at>=NOW()-INTERVAL 30 MINUTE))
                )
                """ + (lock ? " FOR UPDATE" : ""), Long.class, paymentId, feature.name(), start);
    }

    /**
     * 计算所属计费周期的开始日：按套餐生效日对齐的自然月起点，跨月不会错位。
     *
     * @param first 套餐生效日
     * @param today 判定基准日
     * @return 本周期开始日
     */
    static LocalDate monthlyStart(LocalDate first, LocalDate today) {
        long months = ChronoUnit.MONTHS.between(first.withDayOfMonth(1), today.withDayOfMonth(1));
        LocalDate candidate = first.plusMonths(months);
        return candidate.isAfter(today) ? first.plusMonths(months - 1) : candidate;
    }
}
