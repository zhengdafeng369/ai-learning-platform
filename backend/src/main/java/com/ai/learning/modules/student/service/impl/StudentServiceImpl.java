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
    }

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
    }

    @Override
    public void deleteStudent(Long id) {
        access.requireAdmin();
        access.account(id, "STUDENT");
        userMapper.deleteById(id);
    }

    @Override
    public void resetPassword(Long id, String newPassword) {
        access.requireAdmin();
        User user = access.account(id, "STUDENT");
        RegistrationRules.password(newPassword);
        user.setPassword(passwordEncoder.encode(newPassword));
        userMapper.updateById(user);
    }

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
        vo.setLastLoginTime(user.getLastLoginTime());
        vo.setJoinTime(info != null ? info.getJoinTime() : null);
        vo.setCreateTime(user.getCreateTime());
        return vo;
    }
}