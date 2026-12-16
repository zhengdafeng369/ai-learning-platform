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
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/**
 * 班级服务实现：编排权限校验、租户隔离、成员/排课同步与事务边界。
 *
 * <p>拆分说明：成员与费用落库在 {@link ClassConfiguration}，按模板展开课次在
 * {@link ClassScheduling}。本类保留全部 {@code @Transactional} 方法，事务边界与
 * 拆分前一致。</p>
 *
 * <p>并发约定：写班级前统一调用 {@code lockClass}（先租户分布式锁再
 * {@code SELECT ... FOR UPDATE}），保证同一班级的成员同步与排课生成不会互相穿插。</p>
 *
 * <p>可见范围：管理员按租户看全部；教师只能看自己担任班主任或任课教师的班级，
 * 其余请求按「班级不存在」处理，不泄露存在性。</p>
 */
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
    private final ClassConfiguration configuration;
    private final ClassScheduling scheduling;


    /** 班级学生名单：先做可见范围校验，再取在读学生并按 userId 去重。 */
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

    /**
     * 新建班级（或带 id 时复用为更新）：唯一入口同时写入班级、成员与排课模板。
     *
     * <p>任课教师与单节课费必填；新建时先校验年级与同名班级，再锁定租户串行化写入。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addClassWithDetails(ClassCreateDTO dto) {
        staffAccess.requireAdmin();
        if (!ClassConfiguration.isNotEmpty(dto.getAssistantTeacherId())) throw new BusinessException("请选择任课教师");
        if (dto.getAssistantTeacherHourlyRate() == null) throw new BusinessException("请输入单节课费用");
        if (dto.getId() != null) {
            StudentClass existing = lockClass(dto.getId());
            if (!Integer.valueOf(1).equals(existing.getStatus())) {
                throw new BusinessException("请选择正常开课的班级");
            }
            if (ClassConfiguration.isNotEmpty(dto.getStartDate())) existing.setStartDate(LocalDate.parse(dto.getStartDate()));
            if (ClassConfiguration.isNotEmpty(dto.getEndDate())) existing.setEndDate(LocalDate.parse(dto.getEndDate()));
            configuration.saveClassConfiguration(existing, dto);
            syncPlan(existing, dto);
            log.info("[班级更新] classId={}, className={}, tenantId={}, 状态={}", existing.getId(),
                    existing.getClassName(), existing.getTenantId(), existing.getStatus());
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
        configuration.saveClassConfiguration(entity, dto);
        syncPlan(entity, dto);
        log.info("[班级创建] classId={}, className={}, tenantId={}, 年级={}, 容量={}", entity.getId(),
                entity.getClassName(), entity.getTenantId(), entity.getGradeCode(), entity.getMaxStudentCount());
    }

    /** 更新班级：先取班级行锁，只覆盖请求中非空的字段，再同步成员与排课。 */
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
        if (ClassConfiguration.isNotEmpty(dto.getStartDate())) entity.setStartDate(LocalDate.parse(dto.getStartDate()));
        if (ClassConfiguration.isNotEmpty(dto.getEndDate())) entity.setEndDate(LocalDate.parse(dto.getEndDate()));
        configuration.saveClassConfiguration(entity, dto);
        syncPlan(entity, dto);
        log.info("[班级更新] classId={}, className={}, tenantId={}, 状态={}", entity.getId(),
                entity.getClassName(), entity.getTenantId(), entity.getStatus());
    }

    /** 排课预查：只读，班级已存在时按其所属机构校验，否则从任课教师推导租户。 */
    @Override
    public ScheduleConflicts.Preview previewSchedule(ClassCreateDTO dto) {
        staffAccess.requireAdmin();
        Long tenant;
        if (dto.getId() != null) {
            tenant = requireScopedClass(dto.getId(), false).getTenantId();
        } else {
            tenant = staffAccess.readTenant();
            if (tenant == null && ClassConfiguration.isNotEmpty(dto.getAssistantTeacherId())) {
                tenant = staffAccess.account(Long.valueOf(dto.getAssistantTeacherId()), "TEACHER").getTenantId();
            }
        }
        if (tenant == null) return new ScheduleConflicts.Preview(null, List.of());
        return conflicts.preview(dto, tenant, dto.getStudentIds() == null ? Set.of() : ClassConfiguration.parseIds(dto.getStudentIds()));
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

    /**
     * 删除班级：有上课记录时直接拒绝，否则连同排课与成员关系一并清理。
     *
     * <p>删除顺序为排课 → 成员关系 → 班级主体（逻辑删除），整个过程在同一事务内。</p>
     */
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

    /** 班级详情：成员按角色分组回填姓名，排课模板转换成每周时段返回。 */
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

    /** 班级名称下拉：只取正常状态班级，平台管理员看全量，机构账号按租户与教师可见范围过滤。 */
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

    /** 班级分页：年级编码会先归一化，教师身份自动收窄到本人所带班级。 */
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

    /** 生成上课计划：先取班级行锁再展开模板，避免并发生成重复课次。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void generatePlan(Long classId) {
        staffAccess.requireAdmin();
        StudentClass cls = lockClass(classId);
        scheduling.generate(cls);
        log.info("[排课生成] classId={}, className={}, tenantId={}", cls.getId(), cls.getClassName(), cls.getTenantId());
    }



    /** 新增班级主体（简单版）：只写班级表，不创建成员与排课。 */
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
        log.info("[班级创建] classId={}, className={}, tenantId={}, 年级={}", entity.getId(),
                entity.getClassName(), entity.getTenantId(), entity.getGradeCode());
    }

    /** 不带筛选条件的班级分页，等价于全部条件为 null 的重载。 */
    public PageResult<StudentClass> pageQuery(Integer pageNum, Integer pageSize) {
        return pageQuery(pageNum, pageSize, null, null, null);
    }

    // ==================== 私有方法 ====================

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
        entity.setStartDate(ClassConfiguration.isNotEmpty(dto.getStartDate()) ? LocalDate.parse(dto.getStartDate()) : null);
        entity.setEndDate(ClassConfiguration.isNotEmpty(dto.getEndDate()) ? LocalDate.parse(dto.getEndDate()) : null);
        entity.setStatus(1);
        entity.setTenantId(tenantId);
        entity.setCurrentStudentCount(dto.getStudentIds() != null ? dto.getStudentIds().size() : 0);
        return entity;
    }

    private String generateClassCode() {
        String datePart = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String randomPart = String.format("%04d", ThreadLocalRandom.current().nextInt(10000));
        return "CLS" + datePart + randomPart;
    }
}