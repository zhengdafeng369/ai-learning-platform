package com.ai.learning.modules.course.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.teacherStudent.service.StaffAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 教师可上课时段（t_teacher_availability）的读写与排课校验。
 *
 * <p>只有在教师配置了时段时才参与排课校验；未配置视为不限制，兼容存量数据。
 * 写入采用「先删后插」的全量覆盖语义，并在同一事务内对租户行加
 * {@code FOR UPDATE} 锁，避免并发保存互相覆盖。</p>
 */
@Service
@RequiredArgsConstructor
public class TeacherAvailability {
    private final JdbcTemplate db;
    private final StaffAccess access;

    /** 一个可上课窗口，{@code weekDay} 为 1 至 7（周一至周日）。 */
    public record Window(int weekDay, LocalTime startTime, LocalTime endTime) {}

    /** 全量覆盖提交体，最多 35 段，提交后服务端会合并相邻或重叠窗口。 */
    public record Update(List<Window> windows) {}

    /**
     * 读取指定教师的可上课时段。
     *
     * <p>仅管理员可调用，内部按教师所属机构隔离。</p>
     */
    public List<Window> read(long teacher) {
        return windows(tenant(teacher), teacher);
    }

    /**
     * 全量覆盖保存教师的可上课时段。
     *
     * <p>校验每段星期在 1 至 7 且开始时间早于结束时间，随后对租户行加锁、
     * 删除旧记录、按合并后的窗口重新插入。合并规则：同一星期且时间相邻或重叠
     * 的窗口合并为一段。</p>
     *
     * @throws com.ai.learning.framework.exception.BusinessException 段数超过 35 或任一段时间非法
     */
    @Transactional
    public void save(long teacher, Update update) {
        long tenant = tenant(teacher);
        List<Window> windows = update.windows();
        if (windows == null || windows.size() > 35 || windows.stream().anyMatch(window ->
                window == null || window.weekDay() < 1 || window.weekDay() > 7 || window.startTime() == null
                        || window.endTime() == null || !window.startTime().isBefore(window.endTime()))) {
            throw new BusinessException("请填写有效的教师可用时段，最多 35 段");
        }
        db.queryForObject("SELECT id FROM t_tenant WHERE id=? FOR UPDATE", Long.class, tenant);
        db.update("DELETE FROM t_teacher_availability WHERE tenant_id=? AND teacher_id=?", tenant, teacher);
        for (Window window : merge(windows)) {
            db.update("""
                    INSERT INTO t_teacher_availability (tenant_id,teacher_id,week_day,start_time,end_time)
                    VALUES (?,?,?,?,?)
                    """, tenant, teacher, window.weekDay(), window.startTime(), window.endTime());
        }
    }

    /** 按租户与教师读取时段，参数任一为空时返回空列表（表示不做限制）。 */
    List<Window> windows(Long tenant, Long teacher) {
        if (tenant == null || teacher == null) return List.of();
        return db.query("""
                SELECT week_day,start_time,end_time FROM t_teacher_availability
                WHERE tenant_id=? AND teacher_id=? ORDER BY week_day,start_time
                """, (row, i) -> new Window(row.getInt(1), row.getObject(2, LocalTime.class), row.getObject(3, LocalTime.class)),
                tenant, teacher);
    }

    /**
     * 校验课程时间是否落在教师可用时段内，供排课冲突检查调用。
     *
     * <p>教师未配置时段时直接放行；已配置则要求存在一个窗口完整覆盖该课次，
     * 课次日期优先用 {@code planDate}，否则退化为 {@code weekDay}。</p>
     *
     * @throws com.ai.learning.framework.exception.BusinessException 时间不落在任何可用窗口内
     */
    void requireAvailable(CourseSchedule schedule, LocalTime start, LocalTime end, List<Window> windows) {
        if (windows.isEmpty()) return;
        Integer day = schedule.getPlanDate() == null ? schedule.getWeekDay() : Integer.valueOf(schedule.getPlanDate().getDayOfWeek().getValue());
        if (day == null || windows.stream().noneMatch(window ->
                window.weekDay() == day && !start.isBefore(window.startTime()) && !end.isAfter(window.endTime()))) {
            throw new BusinessException("课程时间不在任课教师的可用时段内");
        }
    }

    private long tenant(long teacher) {
        access.requireAdmin();
        return access.targetTenant(access.account(teacher, "TEACHER").getTenantId());
    }

    private List<Window> merge(List<Window> windows) {
        var merged = new ArrayList<Window>();
        for (Window next : windows.stream().sorted(Comparator.comparingInt(Window::weekDay)
                .thenComparing(Window::startTime)).toList()) {
            int lastIndex = merged.size() - 1;
            Window last = lastIndex < 0 ? null : merged.get(lastIndex);
            if (last != null && last.weekDay() == next.weekDay() && !next.startTime().isAfter(last.endTime())) {
                if (next.endTime().isAfter(last.endTime())) merged.set(lastIndex, new Window(last.weekDay(), last.startTime(), next.endTime()));
            } else {
                merged.add(next);
            }
        }
        return merged;
    }
}
