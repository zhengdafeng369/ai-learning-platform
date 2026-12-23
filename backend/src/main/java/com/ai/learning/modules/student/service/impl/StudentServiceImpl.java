package com.ai.learning.modules.student.service.impl;

import com.ai.learning.modules.auth.service.RegistrationSource;
import com.ai.learning.modules.auth.service.RegistrationRules;
import com.ai.learning.modules.teacherStudent.service.StaffAccess;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.util.AesUtil;
import com.ai.learning.modules.classes.mapper.ClassUserMapper;
import com.ai.learning.modules.student.dto.StudentDTO;
import com.ai.learning.modules.student.dto.StudentQueryDTO;
import com.ai.learning.modules.student.entity.StudentInfo;
import com.ai.learning.modules.student.mapper.StudentInfoMapper;
import com.ai.learning.modules.student.service.StudentService;
import com.ai.learning.modules.student.vo.StudentVO;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 学生服务实现：以 t_user 为学生账号主体、t_student_info 为扩展档案，两者在同一事务内成对维护。
 *
 * <p>数据可见性完全依赖 {@link StaffAccess}：机构管理员看全机构，教师仅看与其有关联的学生，
 * 平台管理员可跨机构并需指定目标机构。学生账号一律为 role=STUDENT / userType=INSTITUTION，
 * 独立学生不在这里建。身份证、地址、生日等敏感信息只对管理员返回。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StudentServiceImpl implements StudentService {

    private final UserMapper userMapper;
    private final com.ai.learning.modules.tenant.service.InstitutionCapacity capacity;
    private final StaffAccess access;
    private final StudentInfoMapper studentInfoMapper;
    private final PasswordEncoder passwordEncoder;
    private final ClassUserMapper classUserMapper;
    private final javax.validation.Validator validator;
    private final com.ai.learning.modules.permissions.StudentAccess studentAccess;

    /**
     * 设置学生端登录开关（C）：仅管理员可调用，默认关闭；开启后仍需总开关（A）与所属机构开关（B）同时开启。
     *
     * @throws BusinessException 非管理员、学生不存在/不在管理范围、未选择开关状态
     */
    @Override
    public void setStudentAccess(Long id, Boolean enabled) {
        if (enabled == null) throw new BusinessException("请选择学生端登录权限");
        access.requireAdmin();
        User user = access.account(id, "STUDENT");
        var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        Long operator = authentication != null && authentication.getPrincipal() instanceof Long operatorId ? operatorId : null;
        studentAccess.setStudent(user.getId(), enabled, operator);
    }

    /**
     * 学生分页：先按可见范围收窄（非管理员只查关联学生，无关联时用 1=0 直接返回空），
     * 姓名模糊、手机号精确，年级通过 t_student_info 子查询匹配；身份证只在管理员查询时参与。
     * 身份证列表中加密存储，故同时匹配加密前缀与历史明文两种形态。
     */
    @Override
    public PageResult<StudentVO> pageQuery(StudentQueryDTO query) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT")
                .eq(access.readTenant() != null, User::getTenantId, access.readTenant())
                .like(query.getUserName() != null, User::getUserName, query.getUserName())
                .eq(query.getPhone() != null, User::getPhone, query.getPhone())
                .eq(query.getStatus() != null, User::getStatus, query.getStatus())
                .orderByDesc(User::getCreateTime).orderByDesc(User::getId);
        if (access.isAdmin() && query.getIdCard() != null && !query.getIdCard().isBlank()) {
            String card = query.getIdCard().trim();
            wrapper.apply("(BINARY t_user.id_card LIKE {0} OR BINARY t_user.id_card = {1})",
                    AesUtil.lookupPrefix(card) + "%", AesUtil.legacyLookup(card));
        }
        restrictToManagedStudents(wrapper);
        if (query.getGrade() != null && !query.getGrade().isBlank()) {
            wrapper.apply("""
                    EXISTS (SELECT 1 FROM t_student_info si WHERE si.user_id = t_user.id
                        AND si.tenant_id = t_user.tenant_id AND si.deleted = 0 AND si.grade = {0})
                    """, query.getGrade());
        }

        Page<User> page = new Page<>(query.getPageNum(), query.getPageSize());
        Page<User> result = userMapper.selectPage(page, wrapper);

        List<Long> userIds = result.getRecords().stream().map(User::getId).collect(Collectors.toList());
        Map<Long, StudentInfo> infoMap = userIds.isEmpty() ? Map.of() :
                studentInfoMapper.selectList(new LambdaQueryWrapper<StudentInfo>().in(StudentInfo::getUserId, userIds))
                        .stream().collect(Collectors.toMap(StudentInfo::getUserId, t -> t));

        List<StudentVO> voList = result.getRecords().stream().map(u -> toVO(u, infoMap.get(u.getId()))).collect(Collectors.toList());

        PageResult<StudentVO> pageResult = new PageResult<>();
        pageResult.setRecords(voList);
        pageResult.setTotal(result.getTotal());
        return pageResult;
    }

    /**
     * 学生详情：查询条件自带可见范围，查不到即视为无权限或不存在（不区分二者，避免越权探测）。
     *
     * @throws BusinessException 学生不存在或不在管理范围内
     */
    @Override
    public StudentVO getDetail(Long id) {
        LambdaQueryWrapper<User> scope = new LambdaQueryWrapper<User>()
                .eq(User::getId, id).eq(access.readTenant() != null, User::getTenantId, access.readTenant()).eq(User::getRole, "STUDENT");
        restrictToManagedStudents(scope);
        User user = userMapper.selectOne(scope);
        if (user == null) throw new BusinessException("学生不存在或不在管理范围内");
        StudentInfo info = studentInfoMapper.selectOne(new LambdaQueryWrapper<StudentInfo>().eq(StudentInfo::getUserId, id));
        return toVO(user, info);
    }

    /**
     * 新增学生：校验并归一资料 → 定位目标机构 → 校验学生名额 → 建账号 → 建学生档案。
     *
     * <p>状态未指定时默认启用；注册来源按操作者身份记为平台代建或机构代建。
     *
     * @throws BusinessException 非机构管理员、资料不合规、年级无效、名额已满
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addStudent(StudentDTO dto) {
        dto.setIdCard(RegistrationRules.idCard(dto.getIdCard()));
        dto.setEmail(RegistrationRules.email(dto.getEmail()));
        access.requireAdmin();
        validateInitialPassword(dto.getPassword());
        dto.setPhone(com.ai.learning.modules.auth.service.LoginPhone.require(dto.getPhone()));
        dto.setGrade(checkedGrade(dto.getGrade()));
        User user = new User();
        user.setUserName(dto.getUserName());
        user.setPhone(dto.getPhone());
        user.setEmail(dto.getEmail());
        user.setPassword(passwordEncoder.encode(dto.getPassword()));
        user.setGender(dto.getGender());
        user.setIdCard(dto.getIdCard());
        user.setGrade(dto.getGrade());
        user.setBirthday(dto.getBirthday() != null && !dto.getBirthday().isBlank() ? LocalDate.parse(dto.getBirthday()) : null);
        user.setAddress(dto.getAddress());
        user.setStatus(dto.getStatus() != null ? dto.getStatus() : 1);
        user.setRegistrationSource(RegistrationSource.staffCreation());
        user.setRole("STUDENT");
        user.setUserType("INSTITUTION");
        user.setTenantId(access.targetTenant(dto.getTenantId()));
        capacity.requireSeat(user.getTenantId(), user.getRole(), user.getStatus() == null ? null : user.getStatus().intValue());
        userMapper.insert(user);

        StudentInfo info = new StudentInfo();
        info.setUserId(user.getId());
        info.setGrade(dto.getGrade());
        info.setAddress(dto.getAddress());
        info.setJoinTime(LocalDateTime.now());
        info.setTenantId(user.getTenantId());
        studentInfoMapper.insert(info);
        // 机构开关 B 已开启时，新加入该机构的学生默认允许登录学生端（C 继承 B）
        studentAccess.applyDefaultForNewStudent(user.getId(), user.getTenantId());
        log.info("[学生创建] userId={}, tenantId={}, status={}", user.getId(), user.getTenantId(), user.getStatus());
    }

    /**
     * 批量导入学生：整批同一事务，逐行复用单条新增逻辑，任一行失败整批回滚，
     * 并提示「第 N 行：原因」。导入行必须不带 id（只允许新建），且整批属于同一机构。
     *
     * @throws BusinessException 非机构管理员、条数不在 1~100、手机号批内重复、行校验失败、机构不一致
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void importStudents(List<StudentDTO> students) {
        access.requireAdmin();
        if (students == null || students.isEmpty() || students.size() > 100) {
            throw new BusinessException("每次导入 1 至 100 名学生");
        }
        Long institution = null;
        var phones = new java.util.HashSet<String>();
        // The outer transaction covers every account and its student profile.
        for (int i = 0; i < students.size(); i++) {
            try {
                StudentDTO student = students.get(i);
                if (student == null || student.getId() != null) throw new BusinessException("导入行只能创建新学生");
                var violations = validator.validate(student);
                if (!violations.isEmpty()) throw new BusinessException(violations.iterator().next().getMessage());
                if (!phones.add(student.getPhone())) throw new BusinessException("文件中手机号重复");
                student.setGrade(com.ai.learning.framework.common.GradeCatalog.normalize(student.getGrade()));
                if (student.getGrade() != null && !com.ai.learning.framework.common.GradeCatalog.GRADES.contains(student.getGrade()))
                    throw new BusinessException("请填写有效年级");
                Long target = access.targetTenant(student.getTenantId());
                if (institution != null && !institution.equals(target)) throw new BusinessException("同一批学生必须属于同一个机构");
                institution = target;
                student.setTenantId(target);
                addStudent(student);
            } catch (BusinessException | org.springframework.dao.DuplicateKeyException e) {
                String reason = e instanceof BusinessException ? e.getMessage() : "姓名或手机号已存在";
                throw new BusinessException("第 " + (i + 2) + " 行：" + reason);
            }
        }
        log.info("学生批量导入完成，tenantId={}，count={}", institution, students.size());
    }

    /**
     * 编辑学生：更新账号字段并同步学生档案（档案缺失时补建）。
     *
     * <p>原本停用的账号若本次恢复启用，会重新占用一个学生名额，超额则拒绝。
     * 注意 status 为空会被直接写入（等于清空状态），调用方需带完整表单。
     *
     * @throws BusinessException 非机构管理员、账号不存在/不在本机构、年级无效、名额已满
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStudent(StudentDTO dto) {
        dto.setIdCard(RegistrationRules.idCard(dto.getIdCard()));
        dto.setEmail(RegistrationRules.email(dto.getEmail()));
        dto.setGrade(checkedGrade(dto.getGrade()));
        access.requireAdmin();
        User user = access.account(dto.getId(), "STUDENT");
        if (Byte.valueOf((byte) 2).equals(user.getStatus())) {
            capacity.requireSeat(user.getTenantId(), "STUDENT", dto.getStatus() == null ? 2 : dto.getStatus().intValue());
        }
        user.setUserName(dto.getUserName());
        user.setPhone(dto.getPhone());
        user.setEmail(dto.getEmail());
        user.setGender(dto.getGender());
        user.setIdCard(dto.getIdCard());
        user.setAddress(dto.getAddress());
        user.setGrade(dto.getGrade());
        user.setBirthday(dto.getBirthday() != null && !dto.getBirthday().isBlank() ? LocalDate.parse(dto.getBirthday()) : null);
        user.setStatus(dto.getStatus());
        userMapper.updateById(user);

        StudentInfo info = studentInfoMapper.selectOne(new LambdaQueryWrapper<StudentInfo>().eq(StudentInfo::getUserId, user.getId()));
        if (info == null) {
            info = new StudentInfo();
            info.setUserId(user.getId());
            info.setTenantId(user.getTenantId());
            info.setJoinTime(LocalDateTime.now());
            info.setGrade(dto.getGrade());
            info.setAddress(dto.getAddress());
            studentInfoMapper.insert(info);
        } else {
            info.setGrade(dto.getGrade());
            info.setAddress(dto.getAddress());
            studentInfoMapper.updateById(info);
        }
        log.info("[学生更新] userId={}, tenantId={}, status={}, grade={}", user.getId(), user.getTenantId(), user.getStatus(), user.getGrade());
    }

    /**
     * 删除学生：逻辑删除账号（t_student_info 不级联处理），不释放班级关系与历史练习数据。
     *
     * @throws BusinessException 非机构管理员，或账号不存在/不在本机构
     */
    @Override
    public void deleteStudent(Long id) {
        access.requireAdmin();
        access.account(id, "STUDENT");
        userMapper.deleteById(id);
        log.info("[学生删除] userId={}", id);
    }

    /**
     * 重置学生密码：不校验旧密码，仅校验新密码强度；改密后该学生的旧 token 因会话指纹不一致而失效。
     *
     * @throws BusinessException 非机构管理员、账号不存在/不在本机构、新密码不合规
     */
    @Override
    public void resetPassword(Long id, String newPassword) {
        access.requireAdmin();
        User user = access.account(id, "STUDENT");
        RegistrationRules.password(newPassword);
        user.setPassword(passwordEncoder.encode(newPassword));
        userMapper.updateById(user);
        log.info("[学生密码重置] userId={}, tenantId={}", id, user.getTenantId());
    }

    /**
     * 按班级取正常在班的学生 ID；不做可见范围过滤，调用方需自行保证班级归属本机构。
     */
    @Override
    public List<Long> getStudentIdsByClassId(Long classId) {
        return classUserMapper.selectList(new LambdaQueryWrapper<com.ai.learning.modules.classes.entity.ClassUser>()
                .eq(com.ai.learning.modules.classes.entity.ClassUser::getClassId, classId)
                .eq(com.ai.learning.modules.classes.entity.ClassUser::getStatus, 1)
                .eq(com.ai.learning.modules.classes.entity.ClassUser::getRoleType, "STUDENT"))
                .stream().map(com.ai.learning.modules.classes.entity.ClassUser::getUserId).toList();
    }

    /** 年级统一存「学段+年级」，旧写法先归一，保证与学生注册、导入口径一致。 */
    private static String checkedGrade(String grade) {
        String value = com.ai.learning.framework.common.GradeCatalog.normalize(grade);
        if (value != null && !com.ai.learning.framework.common.GradeCatalog.GRADES.contains(value))
            throw new BusinessException("请选择有效的年级");
        return value;
    }

    private void restrictToManagedStudents(LambdaQueryWrapper<User> wrapper) {
        if (!access.isAdmin()) {
            List<Long> managed = access.managedStudentIds();
            if (managed.isEmpty()) {
                wrapper.apply("1 = 0");
            } else {
                wrapper.in(User::getId, managed);
            }
        }
    }

    private void validateInitialPassword(String password) {
        RegistrationRules.password(password);
    }

    private StudentVO toVO(User user, StudentInfo info) {
        StudentVO vo = new StudentVO();
        vo.setId(user.getId());
        vo.setUserNo(user.getUserNo());
        vo.setRegistrationSource(user.getRegistrationSource());
        vo.setUserName(user.getUserName());
        vo.setPhone(user.getPhone());
        vo.setEmail(user.getEmail());
        vo.setGender(user.getGender() != null ? user.getGender().intValue() : 0);
        vo.setIdCard(access.isAdmin() ? user.getIdCard() : null);
        vo.setBirthday(access.isAdmin() && user.getBirthday() != null ? user.getBirthday().toString() : null);
        vo.setAddress(access.isAdmin() ? (info != null ? info.getAddress() : user.getAddress()) : null);
        vo.setGrade(info != null ? info.getGrade() : null);
        vo.setStatus(user.getStatus() != null ? user.getStatus().intValue() : 0);
        vo.setStudentAccessEnabled(studentAccess.studentEnabled(user.getId()));
        vo.setLastLoginTime(user.getLastLoginTime());
        vo.setJoinTime(info != null ? info.getJoinTime() : null);
        vo.setCreateTime(user.getCreateTime());
        return vo;
    }
}