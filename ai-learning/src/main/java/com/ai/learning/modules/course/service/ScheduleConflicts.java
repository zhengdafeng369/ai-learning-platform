package com.ai.learning.modules.course.service;

import com.ai.learning.modules.classes.dto.ClassCreateDTO;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.course.mapper.CourseScheduleMapper;
import com.ai.learning.modules.student.service.StudentService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class ScheduleConflicts {
    private final CourseScheduleMapper schedules;
    private final StudentService students;
    private final JdbcTemplate db;
    private final TeacherAvailability availability;

    public void lockTenant(Long tenant) {
        if (tenant == null || db.queryForList("SELECT id FROM t_tenant WHERE id = ? FOR UPDATE", Long.class, tenant).isEmpty()) {
            throw new BusinessException("未找到课程所属机构");
        }
    }

    public void checkClass(Long classId, Long tenant) {
        List<CourseSchedule> active = active(tenant);
        var rosters = new java.util.HashMap<Long, List<Long>>();
        var windows = new java.util.HashMap<Long, List<TeacherAvailability.Window>>();
        for (CourseSchedule schedule : active) {
            if (classId.equals(schedule.getClassId())) check(schedule, active, rosters, windows);
        }
    }

    public void check(CourseSchedule candidate) {
        check(candidate, active(candidate.getTenantId()), new java.util.HashMap<>(), new java.util.HashMap<>());
    }

    public record Preview(String room, List<String> students) {}

    /** 预查只读课表，使用和保存校验一致的日期、时段及请假规则。 */
    public Preview preview(ClassCreateDTO dto, Long tenant, Set<Long> selectedStudents) {
        List<CourseSchedule> active = active(tenant);
        List<CourseSchedule> candidates;
        if (dto.getWeekDays() == null) {
            candidates = active.stream().filter(row -> dto.getId() != null && dto.getId().equals(row.getClassId())).toList();
        } else {
            if (dto.getStartDate() == null || dto.getEndDate() == null) return new Preview(null, List.of());
            LocalDate from = LocalDate.parse(dto.getStartDate());
            LocalDate to = LocalDate.parse(dto.getEndDate());
            candidates = dto.getWeekDays().stream().map(slot -> {
                CourseSchedule row = new CourseSchedule();
                row.setStartDate(from);
                row.setEndDate(to);
                row.setWeekDay(slot.getWeekDay());
                row.setStartTime(slot.getStartTime());
                row.setEndTime(slot.getEndTime());
                row.setClassroom(dto.getClassroom());
                return row;
            }).toList();
        }

        String room = null;
        var studentConflicts = new java.util.LinkedHashMap<Long, String>();
        var rosters = new java.util.HashMap<Long, List<Long>>();
        for (CourseSchedule other : active) {
            if (dto.getId() != null && dto.getId().equals(other.getClassId())) continue;
            for (CourseSchedule candidate : candidates) {
                if (!sharesDate(candidate, other) || !timesOverlap(candidate, other)) continue;
                String day = other.getPlanDate() == null ? "星期" + other.getWeekDay() : other.getPlanDate().toString();
                String detail = "「" + other.getCourseName() + "」（" + day + " "
                        + other.getStartTime().substring(0, 5) + "–" + other.getEndTime().substring(0, 5) + "）";
                if (room == null && candidate.getClassroom() != null && !candidate.getClassroom().isBlank()
                        && other.getClassroom() != null && candidate.getClassroom().strip().equalsIgnoreCase(other.getClassroom().strip())) {
                    room = detail;
                }
                if (selectedStudents.isEmpty()) continue;
                for (Long id : participants(other, rosters)) {
                    if (!selectedStudents.contains(id) || studentConflicts.containsKey(id) || isOnLeave(candidate, id)) continue;
                    String name = db.queryForList("SELECT user_name FROM t_user WHERE id = ? AND tenant_id = ?",
                            String.class, id, tenant).stream().findFirst().orElse(null);
                    if (name != null) studentConflicts.put(id, name + "与" + detail + "时间冲突");
                }
            }
        }
        return new Preview(room, List.copyOf(studentConflicts.values()));
    }

    private boolean timesOverlap(CourseSchedule first, CourseSchedule second) {
        try {
            LocalTime start = LocalTime.parse(first.getStartTime());
            LocalTime end = LocalTime.parse(first.getEndTime());
            return start.isBefore(end) && start.isBefore(LocalTime.parse(second.getEndTime()))
                    && LocalTime.parse(second.getStartTime()).isBefore(end);
        } catch (DateTimeParseException | NullPointerException e) {
            return false;
        }
    }

    private boolean isOnLeave(CourseSchedule schedule, Long id) {
        return schedule.getLeaveStudentIds() != null
                && List.of(schedule.getLeaveStudentIds().split(",")).contains(id.toString());
    }

    private List<CourseSchedule> active(Long tenant) {
        return schedules.selectList(new LambdaQueryWrapper<CourseSchedule>()
                .eq(CourseSchedule::getTenantId, tenant).in(CourseSchedule::getStatus, 0, 1)
                .and(q -> q.isNull(CourseSchedule::getPlanDate)
                        .or().ge(CourseSchedule::getPlanDate, LocalDate.now())));
    }

    private void check(CourseSchedule candidate, List<CourseSchedule> active, java.util.Map<Long, List<Long>> rosters,
                       java.util.Map<Long, List<TeacherAvailability.Window>> windows) {
        LocalTime start;
        LocalTime end;
        try {
            start = LocalTime.parse(candidate.getStartTime());
            end = LocalTime.parse(candidate.getEndTime());
        } catch (DateTimeParseException | NullPointerException e) {
            throw new BusinessException("请填写有效的上课起止时间");
        }
        if (!start.isBefore(end)) throw new BusinessException("结束时间必须晚于开始时间");
        availability.requireAvailable(candidate, start, end, windows.computeIfAbsent(candidate.getTeacherId(),
                teacher -> availability.windows(candidate.getTenantId(), teacher)));
        Set<Long> participants = participants(candidate, rosters);
        for (CourseSchedule other : active) {
            if (Objects.equals(candidate.getId(), other.getId()) || !sharesDate(candidate, other)) continue;
            if (!timesOverlap(candidate, other)) continue;
            if (candidate.getClassId() != null && candidate.getClassId().equals(other.getClassId())
                    && (candidate.getPlanDate() == null) != (other.getPlanDate() == null)) continue;
            boolean sameTeacher = candidate.getTeacherId() != null && candidate.getTeacherId().equals(other.getTeacherId());
            var overlappingStudents = participants(other, rosters);
            var sharedStudent = participants.stream().filter(overlappingStudents::contains).findFirst();
            if (sameTeacher || sharedStudent.isPresent()) {
                String participant = sameTeacher ? "任课教师" : db.queryForList(
                        "SELECT user_name FROM t_user WHERE id = ? AND tenant_id = ?", String.class,
                        sharedStudent.orElseThrow(), candidate.getTenantId()).stream().findFirst().orElse("学生");
                String day = other.getPlanDate() != null ? other.getPlanDate().toString() : "每周" + other.getWeekDay();
                throw new BusinessException(participant + "与「" + other.getCourseName() + "」时间冲突（"
                        + day + " " + other.getStartTime() + "–" + other.getEndTime() + "）");
            }
        }
    }

    private Set<Long> participants(CourseSchedule schedule, java.util.Map<Long, List<Long>> rosters) {
        Set<Long> result = new HashSet<>();
        if (schedule.getClassId() != null) result.addAll(rosters.computeIfAbsent(schedule.getClassId(), students::getStudentIdsByClassId));
        if (schedule.getStudentId() != null && schedule.getStudentId() > 0) result.add(schedule.getStudentId());
        result.removeIf(id -> isOnLeave(schedule, id));
        return result;
    }

    static boolean sharesDate(CourseSchedule first, CourseSchedule second) {
        LocalDate start = LocalDate.now();
        LocalDate end = LocalDate.MAX;
        Integer weekday = null;
        for (CourseSchedule schedule : List.of(first, second)) {
            LocalDate lower = schedule.getPlanDate() != null ? schedule.getPlanDate() : schedule.getStartDate();
            LocalDate upper = schedule.getPlanDate() != null ? schedule.getPlanDate() : schedule.getEndDate();
            if (lower != null && lower.isAfter(start)) start = lower;
            if (upper != null && upper.isBefore(end)) end = upper;
            int day = schedule.getPlanDate() != null ? schedule.getPlanDate().getDayOfWeek().getValue()
                    : schedule.getWeekDay() == null ? 0 : schedule.getWeekDay();
            if (day < 1 || day > 7 || weekday != null && weekday != day) return false;
            weekday = day;
        }
        return !start.isAfter(end) && java.time.temporal.ChronoUnit.DAYS.between(start, end)
                >= Math.floorMod(weekday - start.getDayOfWeek().getValue(), 7);
    }
}
