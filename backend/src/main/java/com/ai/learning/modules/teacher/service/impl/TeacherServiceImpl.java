package com.ai.learning.modules.teacher.service.impl;

import com.ai.learning.modules.auth.service.RegistrationSource;
import com.ai.learning.modules.auth.service.RegistrationRules;
import com.ai.learning.modules.teacherStudent.service.StaffAccess;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.teacher.dto.TeacherDTO;
import com.ai.learning.modules.teacher.dto.TeacherQueryDTO;
import com.ai.learning.modules.teacher.entity.TeacherInfo;
import com.ai.learning.modules.teacher.mapper.TeacherInfoMapper;
import com.ai.learning.modules.teacher.service.TeacherService;
import com.ai.learning.modules.teacher.vo.TeacherVO;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 教师管理实现：账号表（t_user）与教师档案表（t_teacher_info）的双写与统计聚合。
 *
 * <p>「删除」是状态置为 2（离职/停用）而非物理删除，删除后不允许再编辑或重置密码；
 * 列表查询有意保留已离职教师并排在末尾，以便追溯历史课时。</p>
 *
 * <p>统计口径：学生数合并了师生绑定、班级成员与排课三种来源并去重；课时数取
 * 已完成排课（状态 4）与无排课关联的已完成上课记录，避免同一次课重复计数。
 * 所有查询都带租户条件，管理员也只能看到本机构或平台全量。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeacherServiceImpl implements TeacherService {

    private static final byte REMOVED_STATUS = 2;

    private final UserMapper userMapper;
    private final com.ai.learning.modules.tenant.service.InstitutionCapacity capacity;
    private final StaffAccess access;
    private final NamedParameterJdbcTemplate jdbc;
    private final TeacherInfoMapper teacherInfoMapper;
    private final PasswordEncoder passwordEncoder;
    private final javax.validation.Validator validator;

    /** 教师分页：仅管理员可调用，已离职教师排在末尾；按学科筛选时先查档案表命中用户。 */
    @Override
    public PageResult<TeacherVO> pageQuery(TeacherQueryDTO query) {
        access.requireAdmin();
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<User>()
                .eq(User::getRole, "TEACHER")
                .eq(access.readTenant() != null, User::getTenantId, access.readTenant())
                .eq(query.getTeacherId() != null, User::getId, query.getTeacherId())
                .like(query.getUserName() != null, User::getUserName, query.getUserName())
                .eq(query.getPhone() != null, User::getPhone, query.getPhone())
                .eq(query.getStatus() != null, User::getStatus, query.getStatus())
                .last("ORDER BY CASE WHEN status = 2 THEN 1 ELSE 0 END, create_time DESC, id DESC");
        if (query.getSubject() != null && !query.getSubject().isBlank()) {
            Long tenant = access.readTenant();
            List<Long> matching = jdbc.queryForList("""
                    SELECT user_id FROM t_teacher_info
                    WHERE deleted = 0 AND TRIM(subject) = :subject AND (:tenant = 0 OR tenant_id = :tenant)
                    """, Map.of("subject", query.getSubject().trim(), "tenant", tenant == null ? 0L : tenant), Long.class);
            if (matching.isEmpty()) {
                PageResult<TeacherVO> empty = new PageResult<>();
                empty.setRecords(List.of());
                empty.setTotal(0L);
                return empty;
            }
            wrapper.in(User::getId, matching);
        }

        Page<User> page = new Page<>(query.getPageNum(), query.getPageSize());
        Page<User> result = userMapper.selectPage(page, wrapper);

        List<Long> userIds = result.getRecords().stream().map(User::getId).toList();
        Map<Long, TeacherInfo> infoMap = userIds.isEmpty() ? Map.of() :
                teacherInfoMapper.selectList(new LambdaQueryWrapper<TeacherInfo>().in(TeacherInfo::getUserId, userIds))
                        .stream().collect(Collectors.toMap(TeacherInfo::getUserId, t -> t));

        Map<Long, Integer> counts = studentCounts(userIds);
        Map<Long, LessonCounts> lessons = lessonCounts(userIds);
        List<TeacherVO> voList = result.getRecords().stream()
                .map(u -> toVO(u, java.util.Optional.ofNullable(infoMap.get(u.getId()))
                        .filter(info -> java.util.Objects.equals(info.getTenantId(), u.getTenantId())).orElse(null), counts.getOrDefault(u.getId(), 0), lessons.get(u.getId()))).toList();

        PageResult<TeacherVO> pageResult = new PageResult<>();
        pageResult.setRecords(voList);
        pageResult.setTotal(result.getTotal());
        return pageResult;
    }

    /** 教师下拉：只返回未删除账号，学科为空时返回 null 而非空串，便于前端过滤。 */
    @Override
    public List<FilterTeacher> filterOptions() {
        access.requireAdmin();
        Long tenant = access.readTenant();
        return jdbc.query("""
                SELECT DISTINCT u.id, u.user_name, NULLIF(TRIM(ti.subject), '') AS subject, t.tenant_name
                FROM t_user u LEFT JOIN t_teacher_info ti
                    ON ti.user_id = u.id AND ti.tenant_id <=> u.tenant_id AND ti.deleted = 0
                LEFT JOIN t_tenant t ON t.id = u.tenant_id AND t.deleted = 0
                WHERE u.deleted = 0 AND u.role = 'TEACHER' AND (:tenant = 0 OR u.tenant_id = :tenant)
                ORDER BY u.user_name, u.id
                """, Map.of("tenant", tenant == null ? 0L : tenant), (rs, row) -> new FilterTeacher(
                rs.getString("id"), rs.getString("user_name"), rs.getString("subject"), rs.getString("tenant_name")));
    }

    /** 教师详情：档案需与账号同租户才算有效，否则按无档案处理。 */
    @Override
    public TeacherVO getDetail(Long id) {
        access.requireAdmin();
        User user = access.account(id, "TEACHER");
        TeacherInfo info = teacherInfoMapper.selectOne(
                new LambdaQueryWrapper<TeacherInfo>().eq(TeacherInfo::getUserId, id)
                        .eq(user.getTenantId() != null, TeacherInfo::getTenantId, user.getTenantId())
                        .isNull(user.getTenantId() == null, TeacherInfo::getTenantId));
        log.info("[教师] 详情查询成功：userId={}", id);
        return toVO(user, info, studentCounts(List.of(id)).getOrDefault(id, 0), lessonCounts(List.of(id)).get(id));
    }

    /**
     * 新增教师：先做身份证/邮箱/学科与初始密码校验，再检查机构席位，最后写入账号与档案。
     *
     * <p>两步写入在同一事务内，档案写入失败不会留下半成品账号。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addTeacher(TeacherDTO dto) {
        dto.setIdCard(RegistrationRules.idCard(dto.getIdCard()));
        dto.setEmail(RegistrationRules.email(dto.getEmail()));
        RegistrationRules.subject(dto.getTeacherInfo() == null ? null : dto.getTeacherInfo().getSubject());
        access.requireAdmin();
        validateInitialPassword(dto.getPassword());
        // 1. 创建用户
        User user = buildUser(dto);
        capacity.requireSeat(user.getTenantId(), user.getRole(), user.getStatus() == null ? null : user.getStatus().intValue());
        userMapper.insert(user);

        // 2. 创建教师扩展信息
        TeacherInfo info = buildTeacherInfo(dto, user);
        teacherInfoMapper.insert(info);

        log.info("[教师] 新增成功：userName={}, userId={}, subject={}",
                user.getUserName(), user.getId(), info.getSubject());
    }

    /** Reuse normal account creation within one transaction so a failed row cannot leave a partial roster. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void importTeachers(Long tenantId, List<TeacherDTO> teachers) {
        access.requireAdmin();
        long institution = access.targetTenant(tenantId);
        if (teachers == null || teachers.isEmpty() || teachers.size() > 100)
            throw new BusinessException("每次导入 1 至 100 名教师");
        var phones = new java.util.HashSet<String>();
        for (int index = 0; index < teachers.size(); index++) {
            TeacherDTO teacher = teachers.get(index);
            try {
                if (teacher == null || teacher.getId() != null
                        || (teacher.getTenantId() != null && !teacher.getTenantId().equals(institution)))
                    throw new BusinessException("导入行只能创建当前机构的教师");
                var violations = validator.validate(teacher);
                if (!violations.isEmpty()) throw new BusinessException(violations.iterator().next().getMessage());
                if (!phones.add(teacher.getPhone())) throw new BusinessException("文件中手机号重复");
                teacher.setTenantId(institution);
                addTeacher(teacher);
            } catch (BusinessException | org.springframework.dao.DuplicateKeyException error) {
                String message = error instanceof BusinessException ? error.getMessage() : "手机号或账号已存在";
                throw new BusinessException("第 " + (index + 2) + " 行：" + message);
            }
        }
        log.info("教师批量导入完成，tenantId={}，count={}", institution, teachers.size());
    }

    /** 编辑教师：账号与档案同时更新，已离职教师不允许修改；档案缺失时补建。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateTeacher(TeacherDTO dto) {
        dto.setIdCard(RegistrationRules.idCard(dto.getIdCard()));
        dto.setEmail(RegistrationRules.email(dto.getEmail()));
        access.requireAdmin();
        User user = access.account(dto.getId(), "TEACHER");

        requireEditable(user);
        updateUserFromDTO(user, dto);
        userMapper.updateById(user);

        TeacherInfo info = teacherInfoMapper.selectOne(
                new LambdaQueryWrapper<TeacherInfo>().eq(TeacherInfo::getUserId, user.getId()));
        if (info != null) {
            updateTeacherInfoFromDTO(info, dto);
            teacherInfoMapper.updateById(info);
        } else {
            TeacherInfo newInfo = buildTeacherInfo(dto, user);
            newInfo.setJoinTime(null);
            teacherInfoMapper.insert(newInfo);
        }
        log.info("[教师] 更新成功：userId={}", user.getId());
    }

    /** 删除教师：仅把账号状态置为 2（离职），重复调用幂等，不触碰历史课时数据。 */
    @Override
    public void deleteTeacher(Long id) {
        access.requireAdmin();
        User user = access.account(id, "TEACHER");
        if (Byte.valueOf(REMOVED_STATUS).equals(user.getStatus())) return;
        User update = new User();
        update.setId(user.getId());
        update.setStatus(REMOVED_STATUS);
        userMapper.updateById(update);
    }

    /** 重置密码：校验密码强度后加密写库，已离职教师拒绝操作。 */
    @Override
    public void resetPassword(Long id, String newPassword) {
        access.requireAdmin();
        User user = access.account(id, "TEACHER");
        requireEditable(user);
        RegistrationRules.password(newPassword);
        user.setPassword(passwordEncoder.encode(newPassword));
        userMapper.updateById(user);
        log.info("[教师] 密码已重置：userId={}", id);
    }

    /** 在职教师精简列表：只返回状态正常的账号，total 为实际条数而非数据库总数。 */
    @Override
    public PageResult<TeacherVO> list() {
        List<User> teachers = userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "TEACHER")
                .eq(User::getStatus, 1)
                .eq(access.readTenant() != null, User::getTenantId, access.readTenant()));

        log.info("[教师] 列表查询成功：count={}", teachers.size());
        List<TeacherVO> voList = teachers.stream().map(t -> {
            TeacherVO vo = new TeacherVO();
            vo.setId(t.getId());
            vo.setUserName(t.getUserName());
            log.info("[教师] 列表查询成功：userId={}", t.getId());
            return vo;
        }).collect(Collectors.toList());

        PageResult<TeacherVO> result = new PageResult<>();
        result.setRecords(voList);
        result.setTotal((long) voList.size());
        return result;
    }
    // ==================== 私有方法 ====================

    private User buildUser(TeacherDTO dto) {
        User user = new User();
        updateUserFromDTO(user, dto);
        user.setPassword(passwordEncoder.encode(dto.getPassword()));
        user.setRegistrationSource(RegistrationSource.staffCreation());
        user.setRole("TEACHER");
        user.setUserType("INSTITUTION");
        user.setTenantId(access.targetTenant(dto.getTenantId()));
        return user;
    }

    private void updateUserFromDTO(User user, TeacherDTO dto) {
        user.setUserName(dto.getUserName());
        user.setPhone(dto.getPhone());
        user.setEmail(dto.getEmail());
        user.setGender(dto.getGender());
        user.setIdCard(dto.getIdCard());
        user.setBirthday(dto.getBirthday() != null && !dto.getBirthday().isBlank() ? LocalDate.parse(dto.getBirthday()) : null);
        user.setAddress(dto.getAddress());
        user.setStatus(dto.getStatus() != null ? dto.getStatus() : 1);
    }

    private TeacherInfo buildTeacherInfo(TeacherDTO dto, User user) {
        TeacherInfo info = new TeacherInfo();
        updateTeacherInfoFromDTO(info, dto);
        info.setUserId(user.getId());
        info.setJoinTime(LocalDateTime.now());
        info.setTenantId(user.getTenantId());
        return info;
    }

    private void updateTeacherInfoFromDTO(TeacherInfo info, TeacherDTO dto) {
        if (dto.getTeacherInfo() != null) {
            info.setSubject(dto.getTeacherInfo().getSubject());
            info.setBaseSalary(dto.getTeacherInfo().getBaseSalary() != null ? dto.getTeacherInfo().getBaseSalary().intValueExact() : 0);
        }
    }

    private void validateInitialPassword(String password) {
        RegistrationRules.password(password);
    }

    private Map<Long, Integer> studentCounts(List<Long> teacherIds) {
        if (teacherIds.isEmpty()) return Map.of();
        return jdbc.query("""
                WITH roster AS (
                    SELECT r.teacher_code AS teacher_id, r.student_code AS student_id, t.tenant_id
                    FROM t_teacher_student r JOIN t_user t ON t.id = r.teacher_code
                    WHERE r.teacher_code IN (:teachers) AND r.bind_status = 1
                        AND (r.org_code IS NULL OR r.org_code = t.tenant_id)
                        AND (r.start_time IS NULL OR r.start_time <= NOW())
                        AND (r.end_time IS NULL OR r.end_time >= NOW())
                    UNION ALL
                    SELECT t.id, m.user_id, c.tenant_id
                    FROM t_class c JOIN t_user t ON t.tenant_id = c.tenant_id AND t.id IN (:teachers)
                    JOIN t_class_user m ON m.class_id = c.id AND m.tenant_id = c.tenant_id
                        AND m.role_type = 'STUDENT' AND m.status = 1
                    WHERE c.deleted = 0 AND c.status = 1
                        AND (c.end_date IS NULL OR c.end_date >= :today)
                        AND (t.id IN (c.assistant_teacher_code, c.head_teacher_code) OR EXISTS (
                            SELECT 1 FROM t_class_user instructor
                            WHERE instructor.class_id = c.id AND instructor.tenant_id = c.tenant_id
                                AND instructor.user_id = t.id AND instructor.status = 1
                                AND instructor.role_type IN ('HEAD_TEACHER', 'ASSISTANT_TEACHER')))
                    UNION ALL
                    SELECT teacher_id, student_id, tenant_id FROM t_course_schedule
                    WHERE teacher_id IN (:teachers) AND student_id > 0 AND deleted = 0
                        AND plan_date IS NOT NULL AND (status = 1 OR (status = 0 AND plan_date >= :today))
                )
                SELECT roster.teacher_id, COUNT(DISTINCT u.id) AS student_count
                FROM roster JOIN t_user u ON u.id = roster.student_id AND u.tenant_id <=> roster.tenant_id
                JOIN t_user teacher ON teacher.id = roster.teacher_id AND teacher.tenant_id <=> roster.tenant_id
                WHERE u.role = 'STUDENT' AND u.status = 1 AND u.deleted = 0
                GROUP BY roster.teacher_id
                """, Map.of("teachers", teacherIds, "today", LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))),
                (rs, row) -> Map.entry(rs.getLong("teacher_id"), rs.getInt("student_count")))
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private void requireEditable(User teacher) {
        if (Byte.valueOf(REMOVED_STATUS).equals(teacher.getStatus())) throw new BusinessException("教师已删除");
    }

    private record LessonCounts(long total, long monthly) {}

    private Map<Long, LessonCounts> lessonCounts(List<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        LocalDate month = java.time.YearMonth.now(java.time.ZoneId.of("Asia/Shanghai")).atDay(1);
        return jdbc.query("""
                WITH completed AS (
                    SELECT s.teacher_id, s.plan_date AS lesson_date
                    FROM t_course_schedule s JOIN t_user u ON u.id = s.teacher_id AND u.tenant_id <=> s.tenant_id
                    WHERE s.teacher_id IN (:ids) AND s.status = 4 AND s.deleted = 0 AND s.plan_date IS NOT NULL
                    UNION ALL
                    SELECT r.teacher_id, r.course_date
                    FROM t_class_record r JOIN t_user u ON u.id = r.teacher_id AND u.tenant_id <=> r.tenant_id
                    WHERE r.teacher_id IN (:ids) AND r.status = 2 AND r.deleted = 0 AND r.course_date IS NOT NULL
                        AND (r.schedule_id IS NULL OR r.schedule_id = 0)
                    GROUP BY r.teacher_id, r.tenant_id, r.course_date, r.start_time, r.end_time, r.class_id,
                        CASE WHEN COALESCE(r.class_id, 0) <= 0 THEN r.student_id ELSE NULL END
                )
                SELECT teacher_id, COUNT(*) AS total,
                       COUNT(CASE WHEN lesson_date >= :from AND lesson_date < :to THEN 1 END) AS monthly
                FROM completed GROUP BY teacher_id
                """, Map.of("ids", ids, "from", month, "to", month.plusMonths(1)), (rs, row) ->
                Map.entry(rs.getLong("teacher_id"), new LessonCounts(rs.getLong("total"), rs.getLong("monthly"))))
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private TeacherVO toVO(User user, TeacherInfo info, int studentCount, LessonCounts lessons) {
        TeacherVO vo = new TeacherVO();
        vo.setId(user.getId());
        vo.setUserNo(user.getUserNo());
        vo.setRegistrationSource(user.getRegistrationSource());
        vo.setUserName(user.getUserName());
        vo.setPhone(user.getPhone());
        vo.setEmail(user.getEmail());
        vo.setGender(user.getGender() != null ? user.getGender().intValue() : 0);
        vo.setIdCard(user.getIdCard());
        vo.setBirthday(user.getBirthday() != null ? user.getBirthday().toString() : null);
        vo.setAddress(user.getAddress());
        vo.setStatus(user.getStatus() != null ? user.getStatus().intValue() : 0);
        vo.setLastLoginTime(user.getLastLoginTime());
        vo.setCreateTime(user.getCreateTime());
        vo.setStudentCount(studentCount);
        vo.setTotalLessons(lessons == null ? 0 : lessons.total());
        vo.setMonthlyLessons(lessons == null ? 0 : lessons.monthly());
        if (info != null) {
            vo.setSubject(info.getSubject());
            vo.setBaseSalary(info.getBaseSalary());
            vo.setCourseCount(info.getCourseCount());
            vo.setJoinTime(info.getJoinTime());
        }
        return vo;
    }
}