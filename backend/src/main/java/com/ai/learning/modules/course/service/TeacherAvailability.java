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

@Service
@RequiredArgsConstructor
public class TeacherAvailability {
    private final JdbcTemplate db;
    private final StaffAccess access;

    public record Window(int weekDay, LocalTime startTime, LocalTime endTime) {}
    public record Update(List<Window> windows) {}

    public List<Window> read(long teacher) {
        return windows(tenant(teacher), teacher);
    }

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

    List<Window> windows(Long tenant, Long teacher) {
        if (tenant == null || teacher == null) return List.of();
        return db.query("""
                SELECT week_day,start_time,end_time FROM t_teacher_availability
                WHERE tenant_id=? AND teacher_id=? ORDER BY week_day,start_time
                """, (row, i) -> new Window(row.getInt(1), row.getObject(2, LocalTime.class), row.getObject(3, LocalTime.class)),
                tenant, teacher);
    }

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
