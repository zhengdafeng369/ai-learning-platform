package com.ai.learning.modules.classes.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.common.GradeCatalog;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.classRecord.entity.ClassRecord;
import com.ai.learning.modules.classRecord.mapper.ClassRecordMapper;
import com.ai.learning.modules.classRecord.vo.ClassStudentVO;
import com.ai.learning.modules.classes.dto.ClassCreateDTO;
import com.ai.learning.modules.classes.entity.ClassUser;
import com.ai.learning.modules.classes.entity.StudentClass;
import com.ai.learning.modules.classes.mapper.ClassMapper;
import com.ai.learning.modules.classes.mapper.ClassUserMapper;
import com.ai.learning.modules.classes.service.ClassService;
import com.ai.learning.modules.classes.vo.ClassVO;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.course.mapper.CourseScheduleMapper;
import com.ai.learning.modules.course.service.ScheduleConflicts;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.teacherStudent.service.StaffAccess;
import com.ai.learning.modules.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ClassServiceImpl extends ServiceImpl<ClassMapper, StudentClass> implements ClassService {

    private final ClassUserMapper classUserMapper;
    private final StaffAccess staffAccess;
    private final ScheduleConflicts conflicts;
    private final UserMapper userMapper;
    private final CourseScheduleMapper courseScheduleMapper;
    private final ClassRecordMapper recordMapper;


    @Override
    public List<ClassStudentVO> getClassStudents(Long classId) {
        requireScopedClass(classId, false);
        // 查询班级学生关联记录
        List<ClassUser> classUsers = classUserMapper.selectList(
                new LambdaQueryWrapper<ClassUser>()
                        .eq(ClassUser::getClassId, classId)
                        .eq(ClassUser::getStatus, 1)
                        .eq(ClassUser::getRoleType, "STUDENT")
                        .isNotNull(ClassUser::getUserId)
                        .orderByAsc(ClassUser::getUserId)
        );
        log.info("[班级API] 获取班级学生列表，共{}个", classUsers.size());
        // 按 userId 去重并转为 VO
        return classUsers.stream()
                .collect(Collectors.toMap(
                        ClassUser::getUserId,
                        cu -> cu,
                        (existing, replacement) -> existing
                ))
                .values()
                .stream()
                .map(cu -> {
                    User user = userMapper.selectById(cu.getUserId());
                    ClassStudentVO vo = new ClassStudentVO();
                    vo.setStudentId(cu.getUserId());
                    vo.setStudentName(user != null ? user.getUserName() : "未知");
                    log.info("[班级API] 转换学生VO，userId={}, studentName={}", vo.getStudentId(), vo.getStudentName());
                    return vo;
                })
                .collect(Collectors.toList());
    }
    // ==================== 新建班级课程 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addClassWithDetails(ClassCreateDTO dto) {
        staffAccess.requireAdmin();
        if (!isNotEmpty(dto.getAssistantTeacherId())) throw new BusinessException("请选择任课教师");
        if (dto.getAssistantTeacherHourlyRate() == null) throw new BusinessException("请输入单节课费用");
        if (dto.getId() != null) {
            StudentClass existing = lockClass(dto.getId());
            if (!Integer.valueOf(1).equals(existing.getStatus())) {
                throw new BusinessException("请选择正常开课的班级");
            }
            if (isNotEmpty(dto.getStartDate())) existing.setStartDate(LocalDate.parse(dto.getStartDate()));
            if (isNotEmpty(dto.getEndDate())) existing.setEndDate(LocalDate.parse(dto.getEndDate()));
            saveClassConfiguration(existing, dto);
            syncPlan(existing, dto);
            return;
        }

        Long requestedTenant = staffAccess.readTenant() == null
                ? staffAccess.account(Long.valueOf(dto.getAssistantTeacherId()), "TEACHER").getTenantId() : null;
        Long tenant = staffAccess.targetTenant(requestedTenant);
        conflicts.lockTenant(tenant);
        String grade = GradeCatalog.normalize(dto.getGradeCode());
        if (dto.getGradeCode() != null && !dto.getGradeCode().isBlank()
                && (grade == null || !GradeCatalog.GRADES.contains(grade)))
            throw new BusinessException("请选择有效的年级");
        validateNewClassName(dto.getClassName(), grade, tenant);
        StudentClass entity = buildClassEntity(dto, tenant);
        this.save(entity);
        saveClassConfiguration(entity, dto);
        syncPlan(entity, dto);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateClassWithDetails(ClassCreateDTO dto) {
        staffAccess.requireAdmin();
        StudentClass entity = lockClass(dto.getId());
        if (dto.getClassName() != null && !dto.getClassName().isBlank()) entity.setClassName(dto.getClassName().trim());
        if (dto.getGradeCode() != null && !dto.getGradeCode().isBlank()) {
            String grade = GradeCatalog.normalize(dto.getGradeCode());
            if (grade == null || !GradeCatalog.GRADES.contains(grade))
                throw new BusinessException("请选择有效的年级");
            entity.setGradeCode(grade);
        }
        if (dto.getClassType() != null) entity.setClassType(dto.getClassType());
        if (dto.getMaxStudentCount() != null) entity.setMaxStudentCount(dto.getMaxStudentCount());
        if (dto.getClassroom() != null) entity.setClassroom(dto.getClassroom());
        if (dto.getDescription() != null) entity.setDescription(dto.getDescription());
        if (isNotEmpty(dto.getStartDate())) entity.setStartDate(LocalDate.parse(dto.getStartDate()));
        if (isNotEmpty(dto.getEndDate())) entity.setEndDate(LocalDate.parse(dto.getEndDate()));
        saveClassConfiguration(entity, dto);
        syncPlan(entity, dto);
    }

    @Override
    public ScheduleConflicts.Preview previewSchedule(ClassCreateDTO dto) {
        staffAccess.requireAdmin();
        Long tenant;
        if (dto.getId() != null) {
            tenant = requireScopedClass(dto.getId(), false).getTenantId();
        } else {
            tenant = staffAccess.readTenant();
            if (tenant == null && isNotEmpty(dto.getAssistantTeacherId())) {
                tenant = staffAccess.account(Long.valueOf(dto.getAssistantTeacherId()), "TEACHER").getTenantId();
            }
        }
        if (tenant == null) return new ScheduleConflicts.Preview(null, List.of());
        return conflicts.preview(dto, tenant, dto.getStudentIds() == null ? Set.of() : parseIds(dto.getStudentIds()));
    }

    private void syncPlan(StudentClass entity, ClassCreateDTO dto) {
        if (dto.getWeekDays() != null) {
            List<CourseSchedule> upcoming = courseScheduleMapper.selectList(new LambdaQueryWrapper<CourseSchedule>()
                    .eq(CourseSchedule::getClassId, entity.getId()).eq(CourseSchedule::getStatus, 0)
                    .eq(CourseSchedule::getCourseType, "班级课程").isNull(CourseSchedule::getOperateType)
                    .gt(CourseSchedule::getPlanDate, LocalDate.now()));
            for (CourseSchedule lesson : upcoming) {
                LocalDate date = lesson.getPlanDate();
                if (entity.getStartDate() == null || entity.getEndDate() == null
                        || date.isBefore(entity.getStartDate()) || date.isAfter(entity.getEndDate())
                        || dto.getWeekDays().stream().noneMatch(slot -> Objects.equals(slot.getWeekDay(), date.getDayOfWeek().getValue())
                                && Objects.equals(slot.getStartTime(), lesson.getStartTime())
                                && Objects.equals(slot.getEndTime(), lesson.getEndTime()))) {
                    courseScheduleMapper.deleteById(lesson.getId());
                }
            }
        }
        if (dto.getWeekDays() != null && !dto.getWeekDays().isEmpty()) {
            generatePlan(entity.getId());
        } else {
            conflicts.checkClass(entity.getId(), entity.getTenantId());
        }
    }

    private void saveClassConfiguration(StudentClass entity, ClassCreateDTO dto) {
        Long classId = entity.getId();
        Long tenantId = entity.getTenantId();
        checkFee(dto.getHeadTeacherClassFee());
        checkFee(dto.getAssistantTeacherHourlyRate());
        if (dto.getHeadTeacherClassFee() != null) entity.setClassFee(dto.getHeadTeacherClassFee());
        if (dto.getAssistantTeacherHourlyRate() != null) entity.setHourlyRate(dto.getAssistantTeacherHourlyRate());

        List<ClassUser> active = classUserMapper.selectList(new LambdaQueryWrapper<ClassUser>()
                .eq(ClassUser::getClassId, classId).eq(ClassUser::getTenantId, tenantId)
                .eq(ClassUser::getStatus, 1));
        Set<Long> head = selectedTeacher(dto.getHeadTeacherId());
        Set<Long> instructor = selectedTeacher(dto.getAssistantTeacherId());
        syncMembers(entity, active, "HEAD_TEACHER", "TEACHER", head);
        syncMembers(entity, active, "ASSISTANT_TEACHER", "TEACHER", instructor);
        Set<Long> students = dto.getStudentIds() == null ? null : parseIds(dto.getStudentIds());
        int studentCount = students == null ? (int) active.stream().filter(m -> "STUDENT".equals(m.getRoleType()))
                .map(ClassUser::getUserId).distinct().count() : students.size();
        if (entity.getMaxStudentCount() != null && entity.getMaxStudentCount() > 0
                && studentCount > entity.getMaxStudentCount()) {
            throw new BusinessException("所选学生人数超过班级上限");
        }
        syncMembers(entity, active, "STUDENT", "STUDENT", students);
        entity.setCurrentStudentCount(studentCount);
        Long teacherId = instructor == null ? active.stream()
                .filter(m -> "ASSISTANT_TEACHER".equals(m.getRoleType())).map(ClassUser::getUserId)
                .findFirst().orElse(entity.getAssistantTeacherCode()) : instructor.stream().findFirst().orElse(null);
        Long headId = head == null ? entity.getHeadTeacherCode() : head.stream().findFirst().orElse(null);
        Long instructorCode = instructor == null ? entity.getAssistantTeacherCode() : teacherId;
        entity.setHeadTeacherCode(null);
        entity.setAssistantTeacherCode(null);
        this.update(entity, new LambdaUpdateWrapper<StudentClass>()
                .eq(StudentClass::getId, classId).eq(StudentClass::getTenantId, tenantId)
                .set(StudentClass::getHeadTeacherCode, headId)
                .set(StudentClass::getAssistantTeacherCode, instructorCode));

        if (dto.getWeekDays() != null) {
            if (!dto.getWeekDays().isEmpty() && (entity.getStartDate() == null || entity.getEndDate() == null
                    || entity.getEndDate().isBefore(entity.getStartDate())
                    || entity.getEndDate().isAfter(entity.getStartDate().plusYears(1)))) {
                throw new BusinessException("请设置有效的课程起止日期，排课范围最长一年");
            }
            if (teacherId == null && !dto.getWeekDays().isEmpty()) {
                throw new BusinessException("请先选择排课的任课教师");
            }
            courseScheduleMapper.delete(new LambdaQueryWrapper<CourseSchedule>()
                    .eq(CourseSchedule::getClassId, classId).isNull(CourseSchedule::getPlanDate));
            for (ClassCreateDTO.WeekDayTime slot : dto.getWeekDays()) {
                courseScheduleMapper.insert(buildSchedule(entity, teacherId, slot, tenantId));
            }
        } else if (instructor != null || dto.getAssistantTeacherHourlyRate() != null) {
            if (instructor != null && teacherId == null && courseScheduleMapper.selectCount(
                    new LambdaQueryWrapper<CourseSchedule>().eq(CourseSchedule::getClassId, classId)
                            .isNull(CourseSchedule::getPlanDate)) > 0) {
                throw new BusinessException("班级已有排课模板，请先指定接任教师");
            }
            if (teacherId == null && dto.getAssistantTeacherHourlyRate() == null) return;
            courseScheduleMapper.update(null, new LambdaUpdateWrapper<CourseSchedule>()
                    .eq(CourseSchedule::getClassId, classId).isNull(CourseSchedule::getPlanDate)
                    .set(teacherId != null, CourseSchedule::getTeacherId, teacherId)
                    .set(dto.getAssistantTeacherHourlyRate() != null, CourseSchedule::getHourlyRate, entity.getHourlyRate()));
        }
    }

    private void syncMembers(StudentClass entity, List<ClassUser> active, String role, String userType, Set<Long> selected) {
        if (selected == null) return;
        Long tenant = entity.getTenantId();
        List<User> users = selected.isEmpty() ? List.of() : userMapper.selectList(new LambdaQueryWrapper<User>()
                .select(User::getId, User::getStatus)
                .in(User::getId, selected).eq(User::getTenantId, tenant).eq(User::getRole, userType));
        if (users.size() != selected.size()) {
            throw new BusinessException("所选教师或学生不属于当前机构，或账号已删除");
        }
        Set<Long> retained = new HashSet<>();
        for (ClassUser member : active) {
            if (!role.equals(member.getRoleType())) continue;
            if (selected.contains(member.getUserId()) && retained.add(member.getUserId())) continue;
            member.setStatus(0);
            member.setLeaveTime(LocalDateTime.now());
            classUserMapper.updateById(member);
        }
        for (User user : users) {
            if (retained.contains(user.getId())) continue;
            if (!Byte.valueOf((byte) 1).equals(user.getStatus())) {
                throw new BusinessException("不能新加入已禁用的教师或学生");
            }
            addClassUser(entity.getId(), user.getId(), userType, role, tenant);
        }
    }

    private Set<Long> selectedTeacher(String teacherId) {
        return teacherId == null ? null : parseIds(isNotEmpty(teacherId) ? List.of(teacherId) : List.of());
    }

    private Set<Long> parseIds(List<String> rawIds) {
        Set<Long> ids = new LinkedHashSet<>();
        try {
            for (String id : rawIds) ids.add(Long.valueOf(id));
        } catch (NumberFormatException e) {
            throw new BusinessException("教师或学生 ID 无效");
        }
        return ids;
    }

    private void checkFee(BigDecimal fee) {
        if (fee != null && (fee.signum() < 0 || fee.stripTrailingZeros().scale() > 2
                || fee.compareTo(new BigDecimal("99999999.99")) > 0)) {
            throw new BusinessException("费用须为非负金额，最多保留两位小数");
        }
    }

    private StudentClass requireScopedClass(Long id, boolean lock) {
        LambdaQueryWrapper<StudentClass> query = new LambdaQueryWrapper<StudentClass>()
                .eq(StudentClass::getId, id).eq(staffAccess.readTenant() != null, StudentClass::getTenantId, staffAccess.readTenant());
        applyTeacherClassScope(query);
        if (lock) query.last("FOR UPDATE");
        StudentClass entity = this.getOne(query);
        if (entity == null) throw new BusinessException("班级不存在或不在当前机构");
        return entity;
    }

    private void applyTeacherClassScope(LambdaQueryWrapper<StudentClass> query) {
        if (staffAccess.isAdmin()) return;
        if (!"TEACHER".equals(TenantContext.getTenantName())) {
            throw new BusinessException("没有班级查看权限");
        }
        Object teacher = org.springframework.security.core.context.SecurityContextHolder.getContext()
                .getAuthentication().getPrincipal();
        List<Long> classes = classUserMapper.selectList(new LambdaQueryWrapper<ClassUser>()
                        .select(ClassUser::getClassId)
                        .eq(ClassUser::getUserId, teacher)
                        .eq(ClassUser::getTenantId, staffAccess.tenant())
                        .eq(ClassUser::getStatus, 1)
                        .in(ClassUser::getRoleType, "HEAD_TEACHER", "ASSISTANT_TEACHER"))
                .stream().map(ClassUser::getClassId).distinct().toList();
        if (classes.isEmpty()) query.apply("1 = 0");
        else query.in(StudentClass::getId, classes);
    }

    private StudentClass lockClass(Long id) {
        StudentClass current = requireScopedClass(id, false);
        conflicts.lockTenant(staffAccess.targetTenant(current.getTenantId()));
        return requireScopedClass(id, true);
    }

    private void validateNewClassName(String name, String grade, Long tenant) {
        if (name == null || name.isBlank()) throw new BusinessException("请输入班级名称");
        if (this.count(new LambdaQueryWrapper<StudentClass>()
                .eq(StudentClass::getTenantId, tenant)
                .eq(StudentClass::getClassName, name.trim())
                .eq(grade != null && !grade.isBlank(), StudentClass::getGradeCode, grade)) > 0) {
            throw new BusinessException("当前机构已有同名班级，请选择已有班级");
        }
    }

    // ==================== 删除班级 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteClass(Long id) {
        staffAccess.requireAdmin();
        lockClass(id);
        log.info("[删除班级] 开始：班级ID={}", id);

        Long recordCount = recordMapper.selectCount(
                new LambdaQueryWrapper<ClassRecord>().eq(ClassRecord::getClassId, id));
        if (recordCount > 0) {
            log.warn("[删除班级] 班级ID={} 有{}条上课记录，禁止删除", id, recordCount);
            throw new BusinessException("该班级已有 " + recordCount + " 条上课记录，无法删除。请先处理上课记录");
        }

        int deletedSchedules = courseScheduleMapper.delete(new LambdaQueryWrapper<CourseSchedule>().eq(CourseSchedule::getClassId, id));
        log.info("[删除班级] 删除排课计划：{}条", deletedSchedules);

        int deletedUsers = classUserMapper.delete(new LambdaQueryWrapper<ClassUser>().eq(ClassUser::getClassId, id));
        log.info("[删除班级] 删除人员关系：{}条", deletedUsers);

        this.removeById(id);
        log.info("[删除班级] 完成：班级ID={}", id);
    }

    // ==================== 详情 ====================

    @Override
    public ClassVO getDetail(Long id) {
        StudentClass entity = requireScopedClass(id, false);

        ClassVO vo = new ClassVO();
        BeanUtil.copyProperties(entity, vo);
        vo.setHeadTeacherClassFee(entity.getClassFee());
        vo.setAssistantTeacherHourlyRate(entity.getHourlyRate());

        List<ClassUser> classUsers = classUserMapper.selectList(
                new LambdaQueryWrapper<ClassUser>().eq(ClassUser::getClassId, id)
                        .eq(ClassUser::getTenantId, entity.getTenantId()).eq(ClassUser::getStatus, 1));

        if (!classUsers.isEmpty()) {
            List<Long> userIds = classUsers.stream().map(ClassUser::getUserId).distinct().collect(Collectors.toList());
            Map<Long, String> nameMap = userMapper.selectBatchIds(userIds)
                    .stream().collect(Collectors.toMap(User::getId, User::getUserName));

            List<String> studentNames = new ArrayList<>();
            List<Long> studentIdList = new ArrayList<>();
            List<ClassVO.StudentOption> studentOptions = new ArrayList<>();

            for (ClassUser cu : classUsers) {
                String name = nameMap.get(cu.getUserId());
                if (name == null) continue;
                switch (cu.getRoleType()) {
                    case "HEAD_TEACHER" -> {
                        vo.setHeadTeacherId(cu.getUserId());
                        vo.setHeadTeacherName(name);
                    }
                    case "ASSISTANT_TEACHER" -> {
                        vo.setAssistantTeacherId(cu.getUserId());
                        vo.setAssistantTeacherName(name);
                    }
                    case "STUDENT" -> {
                        studentIdList.add(cu.getUserId());
                        studentNames.add(name);
                        studentOptions.add(new ClassVO.StudentOption(cu.getUserId().toString(), name));
                    }
                }
            }
            vo.setStudentIds(studentIdList);
            vo.setStudents(studentOptions);
            vo.setStudentNames(String.join("、", studentNames));
        }
        if (vo.getHeadTeacherId() == null && entity.getHeadTeacherCode() != null) {
            User teacher = userMapper.selectById(entity.getHeadTeacherCode());
            if (teacher != null && "TEACHER".equals(teacher.getRole())) {
                vo.setHeadTeacherId(teacher.getId());
                vo.setHeadTeacherName(teacher.getUserName());
            }
        }
        if (vo.getAssistantTeacherId() == null && entity.getAssistantTeacherCode() != null) {
            User teacher = userMapper.selectById(entity.getAssistantTeacherCode());
            if (teacher != null && "TEACHER".equals(teacher.getRole())) {
                vo.setAssistantTeacherId(teacher.getId());
                vo.setAssistantTeacherName(teacher.getUserName());
            }
        }
        // 查询排课计划
        List<CourseSchedule> schedules = courseScheduleMapper.selectList(
                new LambdaQueryWrapper<CourseSchedule>().eq(CourseSchedule::getClassId, id).isNull(CourseSchedule::getPlanDate));
        if (!schedules.isEmpty()) {
            List<ClassVO.WeekDayTime> weekDays = schedules.stream().map(s -> {
                ClassVO.WeekDayTime wd = new ClassVO.WeekDayTime();
                wd.setWeekDay(s.getWeekDay());
                wd.setStartTime(s.getStartTime());
                wd.setEndTime(s.getEndTime());
                return wd;
            }).collect(Collectors.toList());
            vo.setWeekDays(weekDays);
        }
        return vo;
    }

    // ==================== 基础查询 ====================

    @Override
    public List<String> getClassNameList() {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId == null && !TenantContext.isPlatformAdmin()) return Collections.emptyList();
        var query = new LambdaQueryWrapper<StudentClass>()
                .eq(!TenantContext.isPlatformAdmin(), StudentClass::getTenantId, tenantId)
                .eq(StudentClass::getStatus, 1);
        applyTeacherClassScope(query);
        return this.list(query)
                .stream().map(StudentClass::getClassName).distinct().collect(Collectors.toList());
    }

    @Override
    public PageResult<StudentClass> pageQuery(Integer pageNum, Integer pageSize, String className, String gradeCode, Integer status) {
        String grade = GradeCatalog.normalize(gradeCode);
        LambdaQueryWrapper<StudentClass> wrapper = new LambdaQueryWrapper<StudentClass>()
                .eq(staffAccess.readTenant() != null, StudentClass::getTenantId, staffAccess.readTenant())
                .like(className != null, StudentClass::getClassName, className)
                .eq(grade != null, StudentClass::getGradeCode, grade)
                .eq(status != null, StudentClass::getStatus, status)
                .orderByAsc(StudentClass::getGradeCode, StudentClass::getClassName);
        applyTeacherClassScope(wrapper);
        Page<StudentClass> page = new Page<>(pageNum, pageSize);
        Page<StudentClass> result = this.page(page, wrapper);
        PageResult<StudentClass> r = new PageResult<>();
        r.setRecords(result.getRecords());
        r.setTotal(result.getTotal());
        return r;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void generatePlan(Long classId) {
        staffAccess.requireAdmin();
        StudentClass cls = lockClass(classId);
        Set<String> existing = courseScheduleMapper.selectList(new LambdaQueryWrapper<CourseSchedule>()
                .eq(CourseSchedule::getClassId, classId).isNotNull(CourseSchedule::getPlanDate)).stream()
                .map(s -> s.getPlanDate() + "|" + s.getStartTime() + "|" + s.getEndTime())
                .collect(Collectors.toSet());

        if (cls.getStartDate() == null || cls.getEndDate() == null)
            throw new BusinessException("请先设置开始和结束日期");

        // 查询排课模板
        List<CourseSchedule> templates = courseScheduleMapper.selectList(
                new LambdaQueryWrapper<CourseSchedule>()
                        .eq(CourseSchedule::getClassId, classId)
                        .isNull(CourseSchedule::getPlanDate)); // 模板没有planDate

        if (templates.isEmpty()) throw new BusinessException("无排课模板");
        conflicts.checkClass(classId, cls.getTenantId());

        LocalDate current = cls.getStartDate().isBefore(LocalDate.now()) ? LocalDate.now() : cls.getStartDate();
        LocalDate end = cls.getEndDate();
        Long tenantId = cls.getTenantId();
        int count = 0;

        while (!current.isAfter(end)) {
            int weekDay = current.getDayOfWeek().getValue();
            for (CourseSchedule t : templates) {
                if (t.getWeekDay() != null && t.getWeekDay() == weekDay
                        && existing.add(current + "|" + t.getStartTime() + "|" + t.getEndTime())) {
                    CourseSchedule plan = new CourseSchedule();
                    plan.setClassId(classId);
                    plan.setTeacherId(t.getTeacherId());
                    plan.setCourseName(cls.getClassName());
                    plan.setCourseType("班级课程");
                    plan.setWeekDay(weekDay);
                    plan.setStartTime(t.getStartTime());
                    plan.setEndTime(t.getEndTime());
                    plan.setHourlyRate(cls.getHourlyRate());
                    plan.setClassroom(cls.getClassroom());
                    plan.setPlanDate(current);
                    plan.setStatus(0);
                    plan.setTenantId(tenantId);
                    courseScheduleMapper.insert(plan);
                    count++;
                }
            }
            current = current.plusDays(1);
        }
        log.info("[生成计划] 班级ID={}, 新生成{}条计划", classId, count);
    }



    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addClass(StudentClass entity) {
        staffAccess.requireAdmin();
        String grade = GradeCatalog.normalize(entity.getGradeCode());
        if (entity.getGradeCode() != null && !entity.getGradeCode().isBlank()
                && (grade == null || !GradeCatalog.GRADES.contains(grade)))
            throw new BusinessException("请选择有效的年级");
        entity.setGradeCode(grade);
        entity.setTenantId(staffAccess.targetTenant(entity.getTenantId()));
        entity.setCurrentStudentCount(0);
        this.save(entity);
    }

    public PageResult<StudentClass> pageQuery(Integer pageNum, Integer pageSize) {
        return pageQuery(pageNum, pageSize, null, null, null);
    }

    // ==================== 私有方法 ====================

    private void addClassUser(Long classId, Long userId, String userType, String roleType, Long tenantId) {
        ClassUser cu = new ClassUser();
        cu.setClassId(classId);
        cu.setUserId(userId);
        cu.setUserType(userType);
        cu.setRoleType(roleType);
        cu.setStatus(1);
        cu.setJoinTime(LocalDateTime.now());
        cu.setTenantId(tenantId);
        classUserMapper.insert(cu);
    }

    private StudentClass buildClassEntity(ClassCreateDTO dto, Long tenantId) {
        StudentClass entity = new StudentClass();
        entity.setClassName(dto.getClassName().trim());
        entity.setClassCode(generateClassCode());
        entity.setGradeCode(GradeCatalog.normalize(dto.getGradeCode()));
        entity.setClassType(dto.getClassType());
        entity.setMaxStudentCount(dto.getMaxStudentCount() != null ? dto.getMaxStudentCount() : 30);
        entity.setClassroom(dto.getClassroom());
        entity.setDescription(dto.getDescription());
        entity.setClassFee(dto.getHeadTeacherClassFee() != null ? dto.getHeadTeacherClassFee() : BigDecimal.ZERO);
        entity.setHourlyRate(dto.getAssistantTeacherHourlyRate() != null ? dto.getAssistantTeacherHourlyRate() : BigDecimal.ZERO);
        entity.setStartDate(isNotEmpty(dto.getStartDate()) ? LocalDate.parse(dto.getStartDate()) : null);
        entity.setEndDate(isNotEmpty(dto.getEndDate()) ? LocalDate.parse(dto.getEndDate()) : null);
        entity.setStatus(1);
        entity.setTenantId(tenantId);
        entity.setCurrentStudentCount(dto.getStudentIds() != null ? dto.getStudentIds().size() : 0);
        return entity;
    }

    private CourseSchedule buildSchedule(StudentClass entity, Long teacherId, ClassCreateDTO.WeekDayTime wdt, Long tenantId) {
        CourseSchedule schedule = new CourseSchedule();
        schedule.setClassId(entity.getId());
        schedule.setStudentId(0L);
        schedule.setTeacherId(teacherId);
        schedule.setCourseName(entity.getClassName());
        schedule.setCourseType("班级课程");
        schedule.setWeekDay(wdt.getWeekDay());
        schedule.setStartTime(wdt.getStartTime());
        schedule.setEndTime(wdt.getEndTime());
        schedule.setHourlyRate(entity.getHourlyRate());
        schedule.setClassroom(entity.getClassroom());
        schedule.setStartDate(entity.getStartDate());
        schedule.setEndDate(entity.getEndDate());
        schedule.setStatus(1);
        schedule.setTenantId(tenantId);
        return schedule;
    }

    private String generateClassCode() {
        String datePart = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String randomPart = String.format("%04d", ThreadLocalRandom.current().nextInt(10000));
        return "CLS" + datePart + randomPart;
    }

    private boolean isNotEmpty(String str) {
        return str != null && !str.isEmpty();
    }
}