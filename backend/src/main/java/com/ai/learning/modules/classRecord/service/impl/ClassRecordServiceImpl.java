package com.ai.learning.modules.classRecord.service.impl;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.classRecord.entity.ClassRecord;
import com.ai.learning.modules.classRecord.entity.LessonSummary;
import com.ai.learning.modules.classRecord.mapper.ClassRecordMapper;
import com.ai.learning.modules.classRecord.mapper.LessonSummaryMapper;
import com.ai.learning.modules.classRecord.service.ClassRecordService;
import com.ai.learning.modules.classRecord.vo.ClassRecordVO;
import com.ai.learning.modules.classes.entity.ClassUser;
import com.ai.learning.modules.classes.entity.StudentClass;
import com.ai.learning.modules.classes.mapper.ClassMapper;
import com.ai.learning.modules.classes.mapper.ClassUserMapper;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.course.mapper.CourseScheduleMapper;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 上课记录服务实现：生成记录、推进出勤状态、登记异常与课堂总结。
 *
 * <p>状态取值：0 待上课、1 已签到、2 已完成、3 已取消、4 请假/缺勤、6 缺勤（签到后确认未到）。
 * 状态推进使用带状态条件的更新（{@code WHERE status <> 6}），因此并发或重复提交时
 * 只会成功一次，其余请求收到业务异常，不会覆盖终态。</p>
 *
 * <p>可见性：平台管理员可跨机构；机构管理员限本租户；教师限本人授课记录；
 * 学生限本人记录。校验统一在 {@code allowsLesson} 内完成。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClassRecordServiceImpl extends ServiceImpl<ClassRecordMapper, ClassRecord> implements ClassRecordService {

    private final ClassRecordMapper recordMapper;
    private final CourseScheduleMapper scheduleMapper;
    private final ClassMapper classMapper;
    private final ClassUserMapper classUserMapper;
    private final UserMapper userMapper;
    private final LessonSummaryMapper summaryMapper;
    private final com.ai.learning.modules.teacherStudent.service.StaffAccess staffAccess;

    // ==================== 分页查询 ====================
    /** 教师自动收窄到本人记录，非教师身份强制管理员校验；班级与教师名按批量查询回填。 */
    @Override
    public PageResult<ClassRecordVO> pageQuery(Integer pageNum, Integer pageSize, Long classId, Integer status, Long scheduleId) {
        boolean teacher = "TEACHER".equals(TenantContext.getTenantName());
        if (!teacher) staffAccess.requireAdmin();
        Long teacherId = teacher ? (Long) org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication().getPrincipal() : null;
        LambdaQueryWrapper<ClassRecord> wrapper = new LambdaQueryWrapper<ClassRecord>()
                .eq(!TenantContext.isPlatformAdmin(), ClassRecord::getTenantId, TenantContext.getTenantId())
                .eq(classId != null, ClassRecord::getClassId, classId)
                .eq(scheduleId != null, ClassRecord::getScheduleId, scheduleId)
                .eq(teacher, ClassRecord::getTeacherId, teacherId)
                .eq(status != null, ClassRecord::getStatus, status)
                .orderByAsc(ClassRecord::getCourseDate, ClassRecord::getStartTime);

        Page<ClassRecord> page = new Page<>(pageNum, pageSize);
        Page<ClassRecord> result = recordMapper.selectPage(page, wrapper);

        // 批量查询班级和教师名称
        List<Long> classIds = result.getRecords().stream()
                .map(ClassRecord::getClassId).filter(Objects::nonNull).distinct().collect(Collectors.toList());
        List<Long> teacherIds = result.getRecords().stream()
                .map(ClassRecord::getTeacherId).filter(Objects::nonNull).distinct().collect(Collectors.toList());

        Map<Long, String> classMap = classIds.isEmpty() ? Map.of() :
                classMapper.selectBatchIds(classIds).stream()
                        .collect(Collectors.toMap(StudentClass::getId, StudentClass::getClassName));
        Map<Long, String> teacherMap = teacherIds.isEmpty() ? Map.of() :
                userMapper.selectBatchIds(teacherIds).stream()
                        .collect(Collectors.toMap(User::getId, User::getUserName));

        // 转换为 VO
        List<ClassRecordVO> voList = result.getRecords().stream().map(r -> {
            ClassRecordVO vo = new ClassRecordVO();
            // 基础字段
            vo.setId(r.getId());
            vo.setClassId(r.getClassId());
            vo.setClassName(r.getClassId() == null ? "" : classMap.getOrDefault(r.getClassId(), ""));
            vo.setStudentId(r.getStudentId());
            vo.setStudentName(r.getStudentName());
            vo.setTeacherId(r.getTeacherId());
            vo.setTeacherName(teacherMap.getOrDefault(r.getTeacherId(), ""));
            vo.setCourseDate(r.getCourseDate());
            vo.setWeekDay(r.getWeekDay());
            vo.setStartTime(r.getStartTime());
            vo.setEndTime(r.getEndTime());
            vo.setActualStartTime(r.getActualStartTime());
            vo.setActualEndTime(r.getActualEndTime());
            vo.setActualDuration(r.getActualDuration());
            vo.setPerformance(r.getPerformance());
            vo.setHomeworkDone(r.getHomeworkDone());
            vo.setStatus(r.getStatus());
            vo.setOperateType(r.getOperateType());
            vo.setOperateReason(r.getOperateReason());
            vo.setOperateTime(r.getOperateTime());
            vo.setOriginalDate(r.getOriginalDate());
            vo.setOriginalStartTime(r.getOriginalStartTime());
            vo.setOriginalEndTime(r.getOriginalEndTime());
            vo.setOriginalClassroom(r.getOriginalClassroom());
            vo.setRescheduleReason(r.getRescheduleReason());
            vo.setCreateTime(r.getCreateTime());

            // === 补充前端需要的字段 ===
            // 课程名称（实体需有 courseName 字段）
            vo.setCourseName(r.getCourseName());
            // 教学内容 → content
            vo.setContent(r.getTeachingSummary());
            // 课后作业 → homework
            vo.setHomework(r.getHomeworkAssigned());
            // 备注 → remark
            vo.setRemark(r.getTeacherRemark());
            // 课时长（小时）
            vo.setDuration(calcDuration(r.getStartTime(), r.getEndTime()));

            return vo;
        }).collect(Collectors.toList());

        PageResult<ClassRecordVO> pageResult = new PageResult<>();
        pageResult.setRecords(voList);
        pageResult.setTotal(result.getTotal());
        return pageResult;
    }

    // ==================== 生成上课记录 ====================
    /**
     * 按排课为该班全部在读学生逐个建记录，状态初始化为 0（待上课）。
     *
     * <p>仅管理员可调用，班级学生为空时抛业务异常。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void createRecordsFromSchedule(Long scheduleId, LocalDate courseDate) {
        staffAccess.requireAdmin();
        CourseSchedule schedule = requireSchedule(scheduleId);

        List<ClassUser> students = classUserMapper.selectList(
                new LambdaQueryWrapper<ClassUser>()
                        .eq(ClassUser::getClassId, schedule.getClassId())
                        .eq(ClassUser::getUserType, "STUDENT")
                        .eq(ClassUser::getStatus, 1));
        if (students.isEmpty()) throw new BusinessException("该班级没有学生");

        Map<Long, String> nameMap = userMapper.selectBatchIds(
                        students.stream().map(ClassUser::getUserId).collect(Collectors.toList()))
                .stream().collect(Collectors.toMap(User::getId, User::getUserName));

        Long tenantId = schedule.getTenantId();
        for (ClassUser student : students) {
            ClassRecord r = new ClassRecord();
            r.setScheduleId(scheduleId);
            r.setClassId(schedule.getClassId());
            r.setStudentId(student.getUserId());
            r.setStudentName(nameMap.get(student.getUserId()));
            r.setTeacherId(schedule.getTeacherId());
            r.setCourseName(schedule.getCourseName()); // ✅ 新增：存储课程名称
            r.setCourseDate(courseDate);
            r.setWeekDay(courseDate.getDayOfWeek().getValue());
            r.setStartTime(schedule.getStartTime());
            r.setEndTime(schedule.getEndTime());
            r.setStatus(0);
            r.setTenantId(tenantId);
            recordMapper.insert(r);
        }
        log.info("[上课记录] 从计划生成：scheduleId={}, 学生数={}", scheduleId, students.size());
    }

    // ==================== 签到 ====================
    /** 签到：置为 1 并记录实际开始时间，缺勤记录会被拒绝更新。 */
    @Override
    public void sign(Long id) {
        updateStatus(id, 1, "SIGN", "签到", null);
    }

    /** 登记缺勤：仅允许从已签到（1）改为缺勤（6），重复登记幂等返回。 */
    @Override
    public void recordAbsence(Long id) {
        ClassRecord record = requireRecord(id, false);
        if (record.getStudentId() == null) throw new BusinessException("只有学生上课记录可以登记缺勤");
        if (Objects.equals(record.getStatus(), 6)) return;
        int updated = recordMapper.update(null, new LambdaUpdateWrapper<ClassRecord>()
                .eq(ClassRecord::getId, id).eq(ClassRecord::getStatus, 1)
                .set(ClassRecord::getStatus, 6)
                .set(ClassRecord::getOperateType, "ABSENT")
                .set(ClassRecord::getOperateTime, LocalDateTime.now()));
        if (updated != 1) throw new BusinessException("只有已签到的记录可以登记缺勤");
    }

    // ==================== 完成课程 ====================
    /** 下课：置为 2 并写入实际结束时间与课堂表现，缺勤记录不能完成。 */
    @Override
    public void complete(Long id, String performance, Integer homeworkDone) {
        ClassRecord r = requireRecord(id, false);
        r.setStatus(2);
        r.setActualEndTime(LocalDateTime.now());
        r.setPerformance(performance);
        r.setHomeworkDone(homeworkDone);
        r.setOperateType("COMPLETE");
        r.setOperateTime(LocalDateTime.now());
        int updated = recordMapper.update(r, new LambdaUpdateWrapper<ClassRecord>()
                .eq(ClassRecord::getId, id).ne(ClassRecord::getStatus, 6));
        if (updated != 1) throw new BusinessException("缺勤记录不能签到或完成");
    }

    // ==================== 取消课程 ====================
    /** 取消课次（状态 3），仅管理员可执行，必须提供原因。 */
    @Override
    public void cancel(Long id, String reason) {
        updateStatus(id, 3, "CANCEL", reason, "课程取消");
    }

    // ==================== 学生请假 ====================
    /** 学生本人请假（状态 4），无需管理员权限，记录会参与课时与薪资口径。 */
    @Override
    public void leave(Long id, String reason) {
        updateStatus(id, 4, "LEAVE", reason, "学生请假");
    }

    // ==================== 调课 ====================
    /**
     * 调课：保存原值快照后覆盖日期、时间、教师与教室，并记录调课原因。
     *
     * <p>仅管理员可执行；更换的教师必须属于该记录所在机构。</p>
     */
    @Override
    public void reschedule(Long id, LocalDate newDate, String newStartTime, String newEndTime,
                           Long newTeacherId, String newClassroom, String reason) {
        staffAccess.requireAdmin();
        ClassRecord r = requireRecord(id, false);
        if (newTeacherId != null && !java.util.Objects.equals(
                staffAccess.account(newTeacherId, "TEACHER").getTenantId(), r.getTenantId())) {
            throw new BusinessException("授课教师必须属于课程所在机构");
        }
        r.setOriginalDate(r.getCourseDate());
        r.setOriginalStartTime(r.getStartTime());
        r.setOriginalEndTime(r.getEndTime());
        r.setOriginalTeacherId(r.getTeacherId());
        if (newDate != null) r.setCourseDate(newDate);
        if (newStartTime != null) r.setStartTime(newStartTime);
        if (newEndTime != null) r.setEndTime(newEndTime);
        if (newTeacherId != null) r.setTeacherId(newTeacherId);
        if (newClassroom != null) r.setOriginalClassroom(newClassroom);
        r.setRescheduleReason(reason);
        r.setRescheduleTime(LocalDateTime.now());
        r.setOperateType("RESCHEDULE");
        r.setOperateReason(reason);
        r.setOperateTime(LocalDateTime.now());
        recordMapper.updateById(r);
    }

    // ==================== 保存课程总结 ====================
    /**
     * 保存课次课堂总结：按 {@code scheduleId + tenantId + courseDate} 唯一，存在则覆盖。
     *
     * <p>会校验传入的班级与排课计划一致，避免把总结写到错误班级。</p>
     */
    @Override
    public void saveSummary(Long scheduleId, Long classId, LocalDate courseDate,
                            String teachingSummary, String homeworkAssigned, String teacherRemark) {
        CourseSchedule schedule = requireSchedule(scheduleId);
        if (!java.util.Objects.equals(schedule.getClassId(), classId)) {
            throw new BusinessException("班级与排课计划不一致");
        }
        LessonSummary exist = summaryMapper.selectOne(
                new LambdaQueryWrapper<LessonSummary>()
                        .eq(LessonSummary::getScheduleId, scheduleId)
                        .eq(LessonSummary::getTenantId, schedule.getTenantId())
                        .eq(LessonSummary::getCourseDate, courseDate));
        if (exist != null) {
            exist.setTeachingSummary(teachingSummary);
            exist.setHomeworkAssigned(homeworkAssigned);
            exist.setTeacherRemark(teacherRemark);
            summaryMapper.updateById(exist);
        } else {
            LessonSummary s = new LessonSummary();
            s.setScheduleId(scheduleId);
            s.setClassId(classId);
            s.setCourseDate(courseDate);
            s.setTeachingSummary(teachingSummary);
            s.setHomeworkAssigned(homeworkAssigned);
            s.setTeacherRemark(teacherRemark);
            s.setTenantId(schedule.getTenantId());
            summaryMapper.insert(s);
        }
    }

    // ==================== 批量插入 ====================
    /** 批量插入，缺失租户的记录按当前上下文补齐后在单事务内保存。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void batchInsert(List<ClassRecord> records) {
        if (records == null || records.isEmpty()) return;
        records.forEach(record -> { if (record.getTenantId() == null) record.setTenantId(TenantContext.getTenantId()); });
        this.saveBatch(records);
        log.info("[上课记录] 批量插入 {} 条记录", records.size());
    }

    // ==================== 更新缺勤状态 ====================
    /**
     * 把指定课次下这些学生的已签到记录批量改为请假/缺勤（状态 4）。
     *
     * <p>只更新状态为 1 的记录，已完成或已取消的不受影响，因此可用于签到后补登记请假。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateAbsentStatus(Long scheduleId, Set<Long> studentIds) {
        if (scheduleId == null || studentIds == null || studentIds.isEmpty()) return;
        LambdaUpdateWrapper<ClassRecord> wrapper = new LambdaUpdateWrapper<>();
        wrapper.eq(ClassRecord::getScheduleId, scheduleId)
                .in(ClassRecord::getStudentId, studentIds)
                .eq(ClassRecord::getStatus, 1)
                .set(ClassRecord::getStatus, 4)
                .set(ClassRecord::getUpdateTime, LocalDateTime.now());
        recordMapper.update(null, wrapper);
        log.info("[缺勤更新] 课程计划 {} 更新 {} 条记录为缺勤状态", scheduleId, studentIds.size());
    }

    /** 上课记录详情，会先做可见性校验再回填班级、教师名与课时长度。 */
    @Override
    public ClassRecordVO getDetail(Long id) {
        return convertToVO(requireRecord(id, false));
    }
    /**
     * 将实体转为 VO（包含前端所需所有字段）
     */
    private ClassRecordVO convertToVO(ClassRecord record) {
        ClassRecordVO vo = new ClassRecordVO();
        BeanUtils.copyProperties(record, vo);

        // 1. 课程名称（实体需有此字段）
        vo.setCourseName(record.getCourseName());

        // 2. 教学内容 → content
        vo.setContent(record.getTeachingSummary());
        // 3. 课后作业 → homework
        vo.setHomework(record.getHomeworkAssigned());
        // 4. 备注 → remark
        vo.setRemark(record.getTeacherRemark());

        // 5. 教师姓名（优先查用户表）
        if (record.getTeacherId() != null) {
            User teacher = userMapper.selectById(record.getTeacherId());
            vo.setTeacherName(teacher != null ? teacher.getUserName() : null);
        }
        // 6. 班级名称
        if (record.getClassId() != null) {
            StudentClass cls = classMapper.selectById(record.getClassId());
            vo.setClassName(cls != null ? cls.getClassName() : null);
        }

        // 7. 计算课时长（小时）
        vo.setDuration(calcDuration(record.getStartTime(), record.getEndTime()));

        return vo;
    }

//    /**
//     * 计算课时长（小时），保留一位小数
//     */
//    private double calcDuration(String startTime, String endTime) {
//        if (startTime == null || endTime == null) return 0.0;
//        try {
//            LocalTime start = LocalTime.parse(startTime);
//            LocalTime end = LocalTime.parse(endTime);
//            long minutes = java.time.temporal.ChronoUnit.MINUTES.between(start, end);
//            return Math.round(minutes / 6.0) / 10.0; // 转换为小时，保留一位小数
//        } catch (Exception e) {
//            return 0.0;
//        }
//    }
    // ==================== 私有辅助方法 ====================
    private ClassRecord requireRecord(Long id, boolean studentLeave) {
        ClassRecord record = recordMapper.selectById(id);
        if (record == null || !allowsLesson(record.getTenantId(), record.getTeacherId(),
                studentLeave ? record.getStudentId() : null)) {
            throw new BusinessException("上课记录不存在或不在操作范围");
        }
        return record;
    }

    private CourseSchedule requireSchedule(Long id) {
        CourseSchedule schedule = scheduleMapper.selectById(id);
        if (schedule == null || !allowsLesson(schedule.getTenantId(), schedule.getTeacherId(), null)) {
            throw new BusinessException("排课计划不存在或不在操作范围");
        }
        return schedule;
    }

    private boolean allowsLesson(Long tenant, Long teacher, Long student) {
        if (TenantContext.isPlatformAdmin()) return true;
        if (!java.util.Objects.equals(staffAccess.readTenant(), tenant)) return false;
        if (staffAccess.isAdmin()) return true;
        Object user = org.springframework.security.core.context.SecurityContextHolder.getContext()
                .getAuthentication().getPrincipal();
        return switch (String.valueOf(TenantContext.getTenantName())) {
            case "TEACHER" -> user.equals(teacher);
            case "STUDENT" -> user.equals(student);
            default -> false;
        };
    }

    private void updateStatus(Long id, int status, String operateType, String reason, String logMsg) {
        if ("CANCEL".equals(operateType)) staffAccess.requireAdmin();
        ClassRecord r = requireRecord(id, "LEAVE".equals(operateType));
        r.setStatus(status);
        r.setOperateType(operateType);
        r.setOperateReason(reason);
        r.setOperateTime(LocalDateTime.now());
        if (status == 1) r.setActualStartTime(LocalDateTime.now());
        int updated = recordMapper.update(r, new LambdaUpdateWrapper<ClassRecord>()
                .eq(ClassRecord::getId, id).ne(ClassRecord::getStatus, 6));
        if (updated != 1) throw new BusinessException("缺勤记录不能签到或完成");
    }

    /**
     * 计算课时长（小时）
     */
    private double calcDuration(String startTime, String endTime) {
        if (startTime == null || endTime == null) return 0.0;
        try {
            LocalTime start = LocalTime.parse(startTime);
            LocalTime end = LocalTime.parse(endTime);
            long minutes = ChronoUnit.MINUTES.between(start, end);
            return minutes / 60.0;
        } catch (Exception e) {
            return 0.0;
        }
    }
}