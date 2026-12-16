package com.ai.learning.modules.course.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.teacherStudent.service.StaffAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * 教师按「任意日期区间」结算课时薪资，用于补发、离职结算等非整月场景。
 *
 * <p>与 {@link MonthlyTeachingPayroll} 的区别：月度结算是自然月快照，本类按
 * 上次结算截止日到指定截止日的连续区间计算，并允许一个月份只发一次底薪
 * （同月已发过底薪则本次只结算课时费）。所有计算都基于
 * {@link PayrollLessons#COMPLETED_UNPAID}，已结算课次不会重复计费。</p>
 *
 * <p>结算前必须先调用 {@link #preview(Long, LocalDate)} 取得 {@code key}
 * （区间 + 金额 + 课次明细的 SHA-256 指纹），提交时校验该指纹以发现页面数据过期；
 * 写库前用 {@link ScheduleConflicts#lockTenant(Long)} 串行化，且对相同
 * {@code previewKey} 做幂等返回。</p>
 */
@Service
@RequiredArgsConstructor
public class TeachingRangePayroll {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate db;
    private final StaffAccess access;
    private final ScheduleConflicts conflicts;

    /** 一条已保存的区间结算记录，用于结算页历史列表。 */
    public record SavedRange(LocalDate startDate, LocalDate endDate, int courseCount, BigDecimal baseSalary,
                             BigDecimal courseSalary, LocalDateTime settledAt) {}

    /**
     * 区间结算上下文。
     *
     * @param previousEndDate        上次结算截止日，为空表示首次结算
     * @param startDate              本次结算起始日（上次截止日次日，或首节课日期）
     * @param maxEndDate             可选的最大截止日，即今天
     * @param configuredBaseSalary   教师档案中配置的底薪
     * @param history                历史区间结算记录，按截止日倒序
     */
    public record Context(LocalDate previousEndDate, LocalDate startDate, LocalDate maxEndDate, BigDecimal configuredBaseSalary, List<SavedRange> history) {}

    /**
     * 区间结算试算结果，只读不写库。
     *
     * @param baseAlreadyPaid 该截止日所在月份是否已发过底薪，true 时 {@code baseSalary} 为 0
     * @param key             结算指纹，提交时原样回传用于乐观校验
     */
    public record Preview(LocalDate startDate, LocalDate endDate, BigDecimal baseSalary, BigDecimal courseSalary,
                          BigDecimal totalSalary, BigDecimal configuredBaseSalary, boolean baseAlreadyPaid,
                          List<MonthlyTeachingPayroll.Lesson> lessons, String key) {}

    /**
     * 读取结算上下文，用于初始化区间结算页面。
     *
     * @throws com.ai.learning.framework.exception.BusinessException 非管理员或教师不存在/跨机构
     */
    @Transactional(readOnly = true)
    public Context context(Long teacher) {
        long tenant = tenantFor(teacher);
        var history = db.query("""
                SELECT start_date, end_date, course_count, base_salary, course_salary, settled_at
                FROM t_teacher_range_settlement WHERE tenant_id = ? AND teacher_id = ?
                ORDER BY end_date DESC
                """, (rs, row) -> new SavedRange(rs.getObject("start_date", LocalDate.class),
                rs.getObject("end_date", LocalDate.class), rs.getInt("course_count"), rs.getBigDecimal("base_salary"),
                rs.getBigDecimal("course_salary"), rs.getObject("settled_at", LocalDateTime.class)), tenant, teacher);
        LocalDate last = lastEnd(tenant, teacher);
        return new Context(last, startDate(tenant, teacher, last), LocalDate.now(ZONE), configuredBaseSalary(tenant, teacher), history);
    }

    /**
     * 区间结算试算，不写库。
     *
     * @param end 结算截止日，必须落在结算起始日与今天之间
     * @throws com.ai.learning.framework.exception.BusinessException 截止日越界或非管理员
     */
    @Transactional(readOnly = true)
    public Preview preview(Long teacher, LocalDate end) {
        return calculate(tenantFor(teacher), teacher, end);
    }

    /**
     * 确认区间结算并写入结算主表与课次明细。
     *
     * <p>幂等规则：若该截止日已存在结算且指纹一致，直接返回成功；
     * 指纹不一致说明期间数据变化，拒绝执行并提示重新预览。</p>
     *
     * @param expectedKey 预览接口返回的 {@code key}
     * @throws com.ai.learning.framework.exception.BusinessException 指纹不匹配或区间内无已完成未结算课次
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void settle(Long teacher, LocalDate end, String expectedKey) {
        long tenant = tenantFor(teacher);
        conflicts.lockTenant(tenant);
        String savedKey = db.query("""
                SELECT preview_key FROM t_teacher_range_settlement
                WHERE tenant_id = ? AND teacher_id = ? AND end_date = ?
                """, rs -> rs.next() ? rs.getString("preview_key") : null, tenant, teacher, end);
        if (savedKey != null && savedKey.equals(expectedKey)) return;
        Preview preview = calculate(tenant, teacher, end);
        if (!Objects.equals(expectedKey, preview.key())) throw new BusinessException("结算明细已变化，请重新预览");
        if (preview.lessons().isEmpty()) throw new BusinessException("该区间没有已完成且未结算的课程");
        db.update("""
                INSERT INTO t_teacher_range_settlement
                    (tenant_id, teacher_id, start_date, end_date, base_salary, course_salary, course_count, preview_key)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, tenant, teacher, preview.startDate(), end, preview.baseSalary(), preview.courseSalary(),
                preview.lessons().size(), preview.key());
        db.batchUpdate("""
                INSERT INTO t_teacher_range_settlement_lesson
                    (tenant_id, teacher_id, end_date, schedule_id, course_date, course_name, rate)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, preview.lessons().stream().map(lesson -> new Object[]{tenant, teacher, end,
                Long.valueOf(lesson.scheduleId()), lesson.date(), lesson.courseName(), lesson.rate()}).toList());
    }

    private long tenantFor(Long teacher) {
        access.requireAdmin();
        return access.targetTenant(access.account(teacher, "TEACHER").getTenantId());
    }

    private LocalDate lastEnd(long tenant, Long teacher) {
        return db.queryForObject("""
                SELECT MAX(end_date) FROM (
                    SELECT end_date FROM t_teacher_range_settlement WHERE tenant_id = ? AND teacher_id = ?
                    UNION ALL
                    SELECT LAST_DAY(month_start) FROM t_teacher_monthly_settlement WHERE tenant_id = ? AND teacher_id = ?
                ) settlements
                """, LocalDate.class, tenant, teacher, tenant, teacher);
    }

    private LocalDate startDate(long tenant, Long teacher, LocalDate lastEnd) {
        if (lastEnd != null) return lastEnd.plusDays(1);
        LocalDate first = db.queryForObject("""
                SELECT MIN(course_date) FROM (%s) lessons
                WHERE tenant_id = ? AND teacher_id = ? AND course_date <= ?
                """.formatted(PayrollLessons.COMPLETED_UNPAID), LocalDate.class, tenant, teacher, LocalDate.now(ZONE));
        return first == null ? LocalDate.now(ZONE) : first;
    }

    private Preview calculate(long tenant, Long teacher, LocalDate end) {
        LocalDate start = startDate(tenant, teacher, lastEnd(tenant, teacher));
        if (end == null || end.isBefore(start) || end.isAfter(LocalDate.now(ZONE))) {
            throw new BusinessException("截止日期必须在结算起始日和今天之间");
        }
        var lessons = db.query("""
                SELECT schedule_id, course_date, course_name, rate FROM (%s) lessons
                WHERE tenant_id = ? AND teacher_id = ? AND course_date BETWEEN ? AND ?
                ORDER BY course_date, schedule_id
                """.formatted(PayrollLessons.COMPLETED_UNPAID), (rs, row) -> new MonthlyTeachingPayroll.Lesson(rs.getString("schedule_id"),
                rs.getObject("course_date", LocalDate.class), rs.getString("course_name"), rs.getBigDecimal("rate")),
                tenant, teacher, start, end);
        LocalDate month = end.withDayOfMonth(1);
        BigDecimal configured = configuredBaseSalary(tenant, teacher);
        boolean baseAlreadyPaid = Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM t_teacher_range_settlement
                    WHERE tenant_id = ? AND teacher_id = ? AND end_date >= ? AND end_date < ? AND base_salary > 0)
                """, Boolean.class, tenant, teacher, month, month.plusMonths(1)));
        BigDecimal base = lessons.isEmpty() || baseAlreadyPaid ? BigDecimal.ZERO : configured;
        BigDecimal course = lessons.stream().map(MonthlyTeachingPayroll.Lesson::rate).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Preview(start, end, base, course, base.add(course), configured, baseAlreadyPaid, lessons,
                previewKey(tenant, teacher, start, end, base, lessons));
    }

    private BigDecimal configuredBaseSalary(long tenant, Long teacher) {
        return db.queryForObject("""
                SELECT COALESCE(MAX(base_salary), 0) FROM t_teacher_info
                WHERE tenant_id = ? AND user_id = ? AND deleted = 0
                """, BigDecimal.class, tenant, teacher);
    }

    private String previewKey(long tenant, Long teacher, LocalDate start, LocalDate end, BigDecimal base,
                              List<MonthlyTeachingPayroll.Lesson> lessons) {
        StringBuilder content = new StringBuilder().append(tenant).append('|').append(teacher).append('|')
                .append(start).append('|').append(end).append('|').append(base.toPlainString());
        for (var lesson : lessons) {
            String name = Objects.toString(lesson.courseName(), "");
            content.append('|').append(lesson.scheduleId()).append('|').append(lesson.date()).append('|')
                    .append(lesson.rate().toPlainString()).append('|').append(name.length()).append(':').append(name);
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(content.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
