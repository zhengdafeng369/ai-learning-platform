package com.ai.learning.modules.course.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.teacherStudent.service.StaffAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 教师课时薪资的月度核算与结算。
 *
 * <p>薪酬口径 = 底薪 + 按课次费率汇总的课时费。数据来源分两类：未结算月份实时
 * 汇总已完成课次（{@link PayrollLessons#COMPLETED_UNPAID}），已结算月份读取结算快照
 * （t_teacher_monthly_settlement / t_teacher_settlement_lesson），因此历史金额不会
 * 因后续改课而漂移。</p>
 *
 * <p>结算约束：仅管理员可操作；必须在结算月最后一天之后执行；结算前会校验该教师
 * 当月不存在待处理课次（状态 0/1/3）；带 {@code expectedTotal} 时做乐观金额校验，
 * 防止前端数据过期重复结算。写库前统一用 {@link ScheduleConflicts#lockTenant(Long)}
 * 串行化同租户结算。</p>
 */
@Service
@RequiredArgsConstructor
public class MonthlyTeachingPayroll {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final JdbcTemplate db;
    private final StaffAccess access;
    private final ScheduleConflicts conflicts;

    /** 结算明细中的单节课次，{@code rate} 为该课次计费费率。 */
    public record Lesson(String scheduleId, LocalDate date, String courseName, BigDecimal rate) {}

    /** 按费率聚合的小计，用于前端展示「同价课次 × 数量 = 小计」。 */
    public record RateGroup(BigDecimal rate, long quantity, BigDecimal subtotal) {}

    /**
     * 结算列表行，一行对应一名教师在该月的工资单。
     *
     * @param settledAt       非空表示该月已结算，此时金额取自快照
     * @param canSettle       当前是否允许结算（未结算、月份已结束、无待处理课次）
     * @param hasLessonDetails 明细是否完整；为 false 时前端不应展示课次明细
     */
    public record Salary(String teacherId, String teacherName, String tenantName, int courseCount, BigDecimal baseSalary,
                         BigDecimal courseSalary, BigDecimal totalSalary, LocalDateTime settledAt, boolean canSettle,
                         boolean hasLessonDetails, List<RateGroup> rateGroups, List<Lesson> lessons) {}

    private record Account(Long tenantId, Long teacherId, String teacherName, String tenantName, BigDecimal baseSalary,
                           int settledCount, BigDecimal settledCourseSalary, LocalDateTime settledAt, int unresolved) {}

    private record RangeTotal(long teacherId, int count, BigDecimal base, BigDecimal course, LocalDateTime settledAt) {}

    /**
     * 月度工资单，按教师逐行返回本月待结算或已结算的金额。
     *
     * <p>只读不写库。区间结算（t_teacher_range_settlement）产生的记录会并入同一张
     * 工资单一起展示，避免同一教师同一月出现两条互不相识的金额。</p>
     *
     * @param month 结算月份，格式 yyyy-MM
     * @throws com.ai.learning.framework.exception.BusinessException 非管理员或月份格式非法
     */
    @Transactional(readOnly = true)
    public List<Salary> statement(String month) {
        access.requireAdmin();
        YearMonth period = period(month);
        Long tenant = access.readTenant();
        LocalDate first = period.atDay(1);
        LocalDate next = period.plusMonths(1).atDay(1);
        var monthly = salaries(period, tenant, null);
        var rangeTotals = db.query("""
                SELECT p.teacher_id, SUM(p.course_count) AS course_count, SUM(p.base_salary) AS base_salary,
                       SUM(p.course_salary) AS course_salary, MAX(p.settled_at) AS settled_at
                FROM t_teacher_range_settlement p JOIN t_user u
                  ON u.id = p.teacher_id AND u.tenant_id = p.tenant_id
                WHERE p.end_date >= ? AND p.end_date < ? AND (? IS NULL OR p.tenant_id = ?)
                GROUP BY p.teacher_id
                """, (rs, row) -> new RangeTotal(rs.getLong("teacher_id"), rs.getInt("course_count"),
                rs.getBigDecimal("base_salary"), rs.getBigDecimal("course_salary"),
                rs.getObject("settled_at", LocalDateTime.class)), first, next, tenant, tenant);
        if (rangeTotals.isEmpty()) return monthly;
        var ranges = new HashMap<String, RangeTotal>();
        for (RangeTotal range : rangeTotals) ranges.put(Long.toString(range.teacherId()), range);
        var details = lessonsByTeacher("""
                SELECT l.teacher_id, l.schedule_id, l.course_date, l.course_name, l.rate
                FROM t_teacher_range_settlement_lesson l JOIN t_user u
                  ON u.id = l.teacher_id AND u.tenant_id = l.tenant_id
                WHERE l.end_date >= ? AND l.end_date < ? AND (? IS NULL OR l.tenant_id = ?)
                ORDER BY l.course_date, l.schedule_id
                """, first, next, tenant, tenant);
        var result = new ArrayList<Salary>();
        for (Salary row : monthly) {
            RangeTotal saved = ranges.get(row.teacherId());
            if (saved == null || row.settledAt() != null || row.courseCount() > 0 || row.baseSalary().signum() > 0) {
                result.add(row);
            }
            if (saved != null) {
                List<Lesson> lessons = details.getOrDefault(saved.teacherId(), List.of());
                result.add(new Salary(row.teacherId(), row.teacherName(), row.tenantName(), saved.count(),
                        saved.base(), saved.course(), saved.base().add(saved.course()), saved.settledAt(),
                        false, lessons.size() == saved.count(), rateGroups(lessons), lessons));
            }
        }
        return result;
    }

    private List<Salary> salaries(YearMonth period, Long tenant, Long teacher) {
        LocalDate first = period.atDay(1);
        LocalDate next = period.plusMonths(1).atDay(1);
        var accounts = db.query("""
                SELECT u.tenant_id, u.id, u.user_name, t.tenant_name,
                       COALESCE(p.base_salary, CASE WHEN EXISTS (
                          SELECT 1 FROM t_teacher_range_settlement paid_base
                          WHERE paid_base.tenant_id = u.tenant_id AND paid_base.teacher_id = u.id
                            AND paid_base.end_date >= ? AND paid_base.end_date < ? AND paid_base.base_salary > 0
                       ) THEN 0 ELSE COALESCE(ti.base_salary, 0) END) AS base_salary,
                       p.course_count, p.course_salary, p.settled_at,
                       (SELECT COUNT(*) FROM t_course_schedule s WHERE s.tenant_id = u.tenant_id
                          AND s.teacher_id = u.id AND s.deleted = 0 AND s.status IN (0, 1, 3)
                          AND s.plan_date >= ? AND s.plan_date < ?) AS unresolved
                FROM t_user u
                LEFT JOIN t_tenant t ON t.id = u.tenant_id AND t.deleted = 0
                LEFT JOIN t_teacher_info ti ON ti.user_id = u.id AND ti.tenant_id = u.tenant_id AND ti.deleted = 0
                LEFT JOIN t_teacher_monthly_settlement p ON p.tenant_id = u.tenant_id
                    AND p.teacher_id = u.id AND p.month_start = ?
                WHERE u.role = 'TEACHER' AND (? IS NULL OR u.tenant_id = ?) AND (? IS NULL OR u.id = ?)
                    AND (u.deleted = 0 OR p.teacher_id IS NOT NULL OR EXISTS (
                        SELECT 1 FROM t_teacher_range_settlement wage WHERE wage.teacher_id = u.id
                          AND wage.tenant_id = u.tenant_id AND wage.end_date >= ? AND wage.end_date < ?
                    ) OR EXISTS (
                        SELECT 1 FROM t_course_schedule s WHERE s.teacher_id = u.id AND s.tenant_id = u.tenant_id
                          AND s.deleted = 0 AND s.status = 4 AND s.plan_date >= ? AND s.plan_date < ?))
                ORDER BY t.tenant_name, u.user_name, u.id
                """, (rs, row) -> new Account(rs.getObject("tenant_id", Long.class), rs.getLong("id"),
                rs.getString("user_name"), rs.getString("tenant_name"), rs.getBigDecimal("base_salary"),
                rs.getInt("course_count"), rs.getBigDecimal("course_salary"),
                rs.getObject("settled_at", LocalDateTime.class), rs.getInt("unresolved")),
                first, next, first, next, first, tenant, tenant, teacher, teacher, first, next, first, next);
        var pending = lessonsByTeacher("""
                SELECT teacher_id, schedule_id, course_date, course_name, rate
                FROM (%s) lessons
                WHERE course_date >= ? AND course_date < ?
                    AND (? IS NULL OR tenant_id = ?) AND (? IS NULL OR teacher_id = ?)
                ORDER BY course_date, schedule_id
                """.formatted(PayrollLessons.COMPLETED_UNPAID), first, next, tenant, tenant, teacher, teacher);
        var snapshots = lessonsByTeacher("""
                SELECT l.teacher_id, l.schedule_id, l.course_date, l.course_name, l.rate
                FROM t_teacher_settlement_lesson l JOIN t_user u ON u.id = l.teacher_id AND u.tenant_id = l.tenant_id
                WHERE l.month_start = ? AND (? IS NULL OR l.tenant_id = ?) AND (? IS NULL OR l.teacher_id = ?)
                ORDER BY l.course_date, l.schedule_id
                """, first, tenant, tenant, teacher, teacher);

        boolean monthReady = !LocalDate.now(ZONE).isBefore(period.atEndOfMonth());
        return accounts.stream().map(account -> {
            boolean settled = account.settledAt() != null;
            List<Lesson> lessons = (settled ? snapshots : pending).getOrDefault(account.teacherId(), List.of());
            int count = settled ? account.settledCount() : lessons.size();
            BigDecimal courseSalary = settled ? account.settledCourseSalary() :
                    lessons.stream().map(Lesson::rate).reduce(BigDecimal.ZERO, BigDecimal::add);
            boolean hasDetails = !settled || (lessons.size() == count &&
                    lessons.stream().map(Lesson::rate).reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(courseSalary) == 0);
            boolean canSettle = !settled && monthReady && account.unresolved() == 0 && account.tenantId() != null
                    && account.tenantId() > 0 && (count > 0 || account.baseSalary().signum() > 0);
            return new Salary(account.teacherId().toString(), account.teacherName(), account.tenantName(), count,
                    account.baseSalary(), courseSalary, courseSalary.add(account.baseSalary()), account.settledAt(),
                    canSettle, hasDetails, hasDetails ? rateGroups(lessons) : List.of(), hasDetails ? lessons : List.of());
        }).toList();
    }

    private List<RateGroup> rateGroups(List<Lesson> lessons) {
        Map<BigDecimal, Long> rates = new TreeMap<>();
        lessons.forEach(lesson -> rates.merge(lesson.rate(), 1L, Long::sum));
        return rates.entrySet().stream().map(entry -> new RateGroup(entry.getKey(), entry.getValue(),
                entry.getKey().multiply(BigDecimal.valueOf(entry.getValue())))).toList();
    }

    private Map<Long, List<Lesson>> lessonsByTeacher(String sql, Object... params) {
        return db.query(sql, rs -> {
            Map<Long, List<Lesson>> result = new HashMap<>();
            while (rs.next()) {
                result.computeIfAbsent(rs.getLong("teacher_id"), ignored -> new ArrayList<>()).add(
                        new Lesson(rs.getString("schedule_id"), rs.getObject("course_date", LocalDate.class),
                                rs.getString("course_name"), rs.getBigDecimal("rate")));
            }
            return result;
        }, params);
    }

    /** 不校验预期金额的月度结算，等价于 {@code settle(month, teacherId, null)}。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void settle(String month, Long teacherId) {
        settle(month, teacherId, null);
    }

    /**
     * 结算指定教师某个月的课时薪资，并写入月度结算与课次快照。
     *
     * <p>流程：校验管理员与目标教师归属 → 校验月份已结束 → 租户锁串行化 →
     * 重算工资单并做幂等（已结算直接返回）与区间结算互斥检查 → 乐观金额校验 →
     * 写入两张结算表。</p>
     *
     * @param expectedTotal 前端确认的合计金额，可空；非空时必须与重算结果一致
     * @throws com.ai.learning.framework.exception.BusinessException 月份未结束、该月已有区间结算、
     *         仍有待处理课次无工资可结、或金额已变化
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void settle(String month, Long teacherId, BigDecimal expectedTotal) {
        access.requireAdmin();
        long tenant = access.targetTenant(access.account(teacherId, "TEACHER").getTenantId());
        YearMonth period = period(month);
        if (LocalDate.now(ZONE).isBefore(period.atEndOfMonth())) {
            throw new BusinessException("请在该月最后一天或之后结算");
        }
        conflicts.lockTenant(tenant);
        Salary row = salaries(period, tenant, teacherId).stream()
                .findFirst().orElseThrow(() -> new BusinessException("教师不在本机构的结算名单"));
        if (row.settledAt() != null) return;
        if (db.queryForObject("""
                SELECT COUNT(*) FROM t_teacher_range_settlement WHERE tenant_id = ? AND teacher_id = ?
                    AND start_date <= ? AND end_date >= ?
                """, Long.class, tenant, teacherId, period.atEndOfMonth(), period.atDay(1)) > 0) {
            throw new BusinessException("该月已有区间结算，请继续使用区间结算");
        }
        if (!row.canSettle()) {
            throw new BusinessException(row.courseCount() == 0 && row.baseSalary().signum() == 0
                    ? "该教师本月没有待结算工资" : "该教师本月还有待处理的课程，请先调整课程状态");
        }
        if (expectedTotal != null && expectedTotal.compareTo(row.totalSalary()) != 0) {
            throw new BusinessException("待结算金额已变化，请刷新后重新确认");
        }
        LocalDate first = period.atDay(1);
        db.update("""
                INSERT INTO t_teacher_monthly_settlement
                    (tenant_id, teacher_id, month_start, course_count, base_salary, course_salary)
                VALUES (?, ?, ?, ?, ?, ?)
                """, tenant, teacherId, first, row.courseCount(), row.baseSalary(), row.courseSalary());
        db.batchUpdate("""
                INSERT INTO t_teacher_settlement_lesson
                    (tenant_id, teacher_id, month_start, schedule_id, course_date, course_name, rate)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, row.lessons().stream().map(lesson -> new Object[]{tenant, teacherId, first,
                Long.valueOf(lesson.scheduleId()), lesson.date(), lesson.courseName(), lesson.rate()}).toList());
    }

    /**
     * 校验指定课次所在月份尚未结算，供签到/下课等状态变更前调用。
     *
     * <p>已结算月份的课次不能再被确认完成，否则会造成已发工资与课时记录不一致。</p>
     *
     * @param date 课次日期，内部按当月 1 日匹配结算记录
     * @throws com.ai.learning.framework.exception.BusinessException 该月已结算
     */
    public void requireOpen(Long tenant, Long teacher, LocalDate date) {
        if (db.queryForObject("""
                SELECT COUNT(*) FROM t_teacher_monthly_settlement
                WHERE tenant_id = ? AND teacher_id = ? AND month_start = ?
                """, Long.class, tenant, teacher, date.withDayOfMonth(1)) > 0) {
            throw new BusinessException("该教师所属月份已结算，无法再确认此课程");
        }
    }

    private YearMonth period(String month) {
        try {
            return YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw new BusinessException("请选择有效的结算月份");
        }
    }
}
