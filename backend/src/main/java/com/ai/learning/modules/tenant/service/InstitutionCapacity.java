package com.ai.learning.modules.tenant.service;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;

/**
 * 机构套餐容量（学生/教师名额、AI 月调用额度、存储空间）的运行时校验与统计。
 *
 * <p>限额来源是开通时拷贝到 t_tenant 的快照字段，任一项为 null 表示不限。校验前会
 * {@code SELECT ... FOR UPDATE} 锁住机构行，保证并发开户/上传时不会超出名额；
 * 因此名校验方法都要求调用方已经开启事务（传播级别 MANDATORY），没有事务会直接抛异常。
 * 统计口径只算未删除、未停用（status≠2）且非独立用户（user_type 不以 INDEPENDENT 开头）的账号，
 * AI 额度按自然月（Asia/Shanghai）累计。
 */
@Service
@RequiredArgsConstructor
public class InstitutionCapacity {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate db;

    /**
     * 用量快照，供机构资料页展示；数值为 0 表示尚未使用。
     */
    public record Usage(int students, int teachers, int calls, int storageMb) {}

    private record Limits(Integer students, Integer teachers, Integer calls, Integer storage) {}

    private Limits lock(Long tenant) {
        if (tenant == null || tenant <= 0) return null;
        return db.query("""
                SELECT student_limit, teacher_limit, api_call_limit, storage_limit
                FROM t_tenant WHERE id=? AND COALESCE(deleted,0)=0 FOR UPDATE
                """, rs -> rs.next() ? new Limits(rs.getObject(1, Integer.class), rs.getObject(2, Integer.class),
                rs.getObject(3, Integer.class), rs.getObject(4, Integer.class)) : null, tenant);
    }

    /**
     * 新增学生/教师账号前校验名额；停用（status=2）或非学生/教师角色直接放行。
     *
     * @param tenant 所属机构，为空或非正数时不做限制
     * @throws BusinessException 名额已用完
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireSeat(Long tenant, String role, Integer status) {
        if (!"STUDENT".equals(role) && !"TEACHER".equals(role) || Integer.valueOf(2).equals(status)) return;
        var limits = lock(tenant);
        if (limits == null) return;
        Integer limit = "STUDENT".equals(role) ? limits.students() : limits.teachers();
        if (limit == null) return;
        long used = seats(tenant, role, true);
        if (used >= limit)
            throw new BusinessException("STUDENT".equals(role) ? "机构学生名额已用完" : "机构教师名额已用完");
    }

    /**
     * 上传试卷图片前校验存储空间，按 t_practice_image.file_size 累计已用字节数。
     *
     * @param bytes 本次待写入的字节数
     * @throws BusinessException 剩余空间不足
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireUploadStorage(Long tenant, long bytes) {
        var limits = lock(tenant);
        if (limits == null || limits.storage() == null) return;
        long used = storageBytes(tenant, true);
        long max = limits.storage() * 1024L * 1024L;
        if (bytes > max - used) throw new BusinessException("机构试卷图片存储空间不足");
    }

    /**
     * 统计机构当前用量（只读、不加锁，允许与其他请求并发）；存储与 AI 次数按月度口径换算。
     */
    public Usage usage(long tenant) {
        return new Usage(Math.toIntExact(seats(tenant, "STUDENT", false)),
                Math.toIntExact(seats(tenant, "TEACHER", false)), Math.toIntExact(monthlyRequests(tenant, month(), false)),
                Math.toIntExact((storageBytes(tenant, false) + 1048575L) / 1048576L));
    }

    private long seats(long tenant, String role, boolean locked) {
        return db.queryForObject("""
                SELECT COUNT(*) FROM t_user WHERE tenant_id=? AND role=? AND COALESCE(deleted,0)=0
                  AND COALESCE(status,1)<>2
                  AND COALESCE(user_type,'INSTITUTION') NOT LIKE 'INDEPENDENT%'
                """ + (locked ? " FOR UPDATE" : ""), Long.class, tenant, role);
    }

    private long storageBytes(long tenant, boolean locked) {
        return db.queryForObject("""
                SELECT COALESCE(SUM(i.file_size),0)
                FROM t_practice_image i JOIN t_practice p ON p.id=i.practice_id
                WHERE p.tenant_id=? AND COALESCE(p.deleted,0)=0
                """ + (locked ? " FOR UPDATE" : ""), Long.class, tenant);
    }

    /**
     * 按练习 ID 反查所属机构并锁定该机构行，用于把同一机构的额度消耗串行化。
     *
     * @return 练习所属机构 ID；练习属于独立用户（不限额度）时返回 null，不加锁
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Long lockForPractice(long practiceId) {
        Long tenant = db.query("""
                SELECT p.tenant_id FROM t_practice p
                LEFT JOIN t_user u ON u.id=p.user_id
                WHERE p.id=? AND COALESCE(u.user_type,'INSTITUTION') NOT LIKE 'INDEPENDENT%'
                """, rs -> rs.next() ? rs.getObject(1, Long.class) : null, practiceId);
        lock(tenant);
        return tenant;
    }

    /**
     * 占用一次本月 AI 调用额度（带计数累加，需在调用 AI 之前执行，失败即中止本次请求）。
     *
     * <p>该方法是独立事务（REQUIRED）：即使外层业务后续回滚，已消耗的额度也不会退回。
     *
     * @throws BusinessException 本月额度已用完
     */
    @Transactional
    public void reserveAiRequest(Long tenant) {
        var limits = lock(tenant);
        if (limits == null) return;
        var month = month();
        long used = monthlyRequests(tenant, month, true);
        if (limits.calls() != null && used >= limits.calls())
            throw new BusinessException("机构本月 AI 请求额度已用完");
        db.update("""
                INSERT INTO t_institution_ai_usage(tenant_id,usage_month,request_count) VALUES (?,?,1)
                ON DUPLICATE KEY UPDATE request_count=request_count+1
                """, tenant, month);
    }
    private LocalDate month() {
        return LocalDate.now(ZONE).withDayOfMonth(1);
    }

    private long monthlyRequests(long tenant, LocalDate month, boolean locked) {
        return db.query("""
                SELECT request_count FROM t_institution_ai_usage WHERE tenant_id=? AND usage_month=?
                """ + (locked ? " FOR UPDATE" : ""), rs -> rs.next() ? rs.getLong(1) : 0L, tenant, month);
    }
}
