package com.ai.learning.modules.user.service.impl;

import com.ai.learning.modules.auth.service.RegistrationSource;
import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.tenant.entity.Tenant;
import com.ai.learning.modules.tenant.mapper.TenantMapper;
import com.ai.learning.modules.student.entity.StudentInfo;
import com.ai.learning.modules.student.mapper.StudentInfoMapper;
import com.ai.learning.modules.teacher.entity.TeacherInfo;
import com.ai.learning.modules.teacher.mapper.TeacherInfoMapper;
import com.ai.learning.modules.user.dto.UserQueryDTO;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.mapper.UserMapper;
import com.ai.learning.modules.user.service.UserService;
import com.ai.learning.modules.user.vo.UserVO;
import com.ai.learning.modules.userRole.entity.UserRole;
import com.ai.learning.modules.userRole.mapper.UserRoleMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 用户服务实现。除了写 t_user，还负责账号的连带数据与会话安全前提：
 *
 * <ul>
 *   <li>保存时统一做手机号/邮箱/身份证/密码校验，补 userNo，密码只在非 BCrypt 形态时加密（幂等）；</li>
 *   <li>按 userType 解析租户：机构用户需通过 StaffAccess 确定目标机构并占名额，
 *       独立用户保存后用自身 ID 回填 tenantId，SAAS_ADMIN 用 0 占位；</li>
 *   <li>按角色补建或更新教师档案、学生档案，并维护 user_role 关联（角色 ID 先加锁校验）。</li>
 * </ul>
 *
 * <p>写方法都在事务内，任一步失败不会留下「有账号无档案」的脏数据。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements UserService {

    private final BCryptPasswordEncoder passwordEncoder;
    private final com.ai.learning.modules.tenant.service.InstitutionCapacity capacity;
    private final TenantMapper tenantMapper;
    private final UserRoleMapper userRoleMapper;
    private final com.ai.learning.modules.role.mapper.RoleMapper roleMapper;
    private final TeacherInfoMapper teacherInfoMapper;
    private final StudentInfoMapper studentInfoMapper;
    private final com.ai.learning.modules.teacherStudent.service.StaffAccess staffAccess;

    /**
     * 新增账号的完整流程：校验 → 补编号 → 加密 → 定租户 → 占名额 → 落库 → 同步教师/学生档案。
     *
     * <p>注册来源未指定时按操作者身份补为平台代建或机构代建。
     *
     * @throws BusinessException 密码/手机号/邮箱/身份证不合规、用户类型为空或未知、机构名额已满、落库失败
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean save(User entity) {
        com.ai.learning.modules.auth.service.RegistrationRules.password(entity.getPassword());
        entity.setPhone(com.ai.learning.modules.auth.service.LoginPhone.require(entity.getPhone()));
        entity.setEmail(com.ai.learning.modules.auth.service.RegistrationRules.email(entity.getEmail()));
        entity.setIdCard(com.ai.learning.modules.auth.service.RegistrationRules.idCard(entity.getIdCard()));
        log.info("[用户创建] userName={}, userType={}, role={}", entity.getUserName(), entity.getUserType(), entity.getRole());
        if (entity.getRegistrationSource() == null) entity.setRegistrationSource(RegistrationSource.staffCreation());
        generateUserNoIfNeeded(entity);
        encodePasswordIfNeeded(entity);
        resolveTenantId(entity);
        inferRoleIfNeeded(entity);

        if ("INSTITUTION".equals(entity.getUserType())) {
            capacity.requireSeat(entity.getTenantId(), entity.getRole(), entity.getStatus() == null ? null : entity.getStatus().intValue());
        }
        boolean saved = super.save(entity);
        if (!saved) throw new BusinessException("用户保存失败");

        handleIndependentUser(entity);
        handleTeacherInfo(entity);
        handleStudentInfo(entity);

        log.info("[用户创建] 完成：userId={}, tenantId={}", entity.getId(), entity.getTenantId());
        return true;
    }

    /**
     * 新增账号并写入角色关联；roleIds 为空表示只建账号不分配角色。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean saveWithRoles(User entity, List<Long> roleIds) {
        boolean saved = this.save(entity);
        if (saved && roleIds != null && !roleIds.isEmpty()) assignRoles(entity.getId(), roleIds);
        return saved;
    }

    /**
     * 覆盖父类实现：仅为了在更新时把明文密码加密，避免各处 update 传明文导致登录失败。
     */
    @Override
    public boolean updateById(User entity) { encodePasswordIfNeeded(entity); return super.updateById(entity); }

    /**
     * 更新账号并维护角色关联：机构用户改角色或从停用恢复时重新校验名额，
     * roleIds 为 null 不动角色，非 null 则先删后建（空列表等于清空角色）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean updateWithRoles(User entity, List<Long> roleIds) {
        User previous = getById(entity.getId());
        if (previous != null && "INSTITUTION".equals(previous.getUserType())) {
            String role = entity.getRole() == null ? previous.getRole() : entity.getRole();
            Byte state = entity.getStatus() == null ? previous.getStatus() : entity.getStatus();
            if (!java.util.Objects.equals(role, previous.getRole()) || Byte.valueOf((byte) 2).equals(previous.getStatus())) {
                capacity.requireSeat(previous.getTenantId(), role, state == null ? null : state.intValue());
            }
        }
        boolean updated = this.updateById(entity);
        if (updated) {
            log.info("[用户更新] userId={}, 原状态={}, 现状态={}, 原角色={}, 现角色={}", entity.getId(),
                    previous == null ? null : previous.getStatus(),
                    entity.getStatus() == null && previous != null ? previous.getStatus() : entity.getStatus(),
                    previous == null ? null : previous.getRole(),
                    entity.getRole() == null && previous != null ? previous.getRole() : entity.getRole());
            if (roleIds != null) updateRoles(entity.getId(), roleIds);
            updateTeacherInfoIfNeeded(entity);
        }
        return updated;
    }

    /**
     * 账号详情：附带角色 ID 与名称列表，教师/学生再补各自的扩展字段。
     *
     * @throws BusinessException 用户不存在
     */
    @Override
    public UserVO getDetail(Long id) {
        User user = this.getById(id);
        if (user == null) throw new BusinessException("用户不存在");
        UserVO detail = toVO(user);
        List<Long> ids = userRoleMapper.selectList(new LambdaQueryWrapper<UserRole>()
                .eq(UserRole::getUserId, id)).stream().map(UserRole::getRoleId).toList();
        var roles = ids.isEmpty() ? java.util.List.<com.ai.learning.modules.role.entity.Role>of()
                : roleMapper.selectBatchIds(ids);
        detail.setRoleIds(roles.stream().map(com.ai.learning.modules.role.entity.Role::getId).toList());
        detail.setRoleNames(roles.stream().map(com.ai.learning.modules.role.entity.Role::getRoleName).toList());
        return detail;
    }

    /**
     * 修改密码：校验旧密码后重新加密。不校验新密码强度（由调用方/DTO 负责），
     * 改密成功后旧 JWT 因会话指纹不匹配而失效（见 AuthSessions）。
     *
     * @throws BusinessException 用户不存在或旧密码错误
     */
    @Override
    public void changePassword(Long userId, String oldPassword, String newPassword) {
        User user = this.getById(userId);
        if (user == null) throw new BusinessException("用户不存在");
        if (!passwordEncoder.matches(oldPassword, user.getPassword())) throw new BusinessException("旧密码错误");
        user.setPassword(passwordEncoder.encode(newPassword));
        this.updateById(user);
        log.info("[账号安全] 密码已修改 userId={}", userId);
    }

    /**
     * 账号分页查询：用户名模糊、手机号精确；role=ADMIN 时兼容三种管理员写法；
     * userType 支持 INSTITUTION / INDEPENDENT 分组（覆盖历史遗留的 user_type 取值）。
     * 结果会批量补齐机构名称、教师扩展与学生扩展，避免逐条查询。
     */
    @Override
    public PageResult<UserVO> pageQuery(UserQueryDTO query) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<User>()
                .like(org.springframework.util.StringUtils.hasText(query.getUserName()), User::getUserName, query.getUserName() == null ? null : query.getUserName().strip())
                .eq(org.springframework.util.StringUtils.hasText(query.getPhone()), User::getPhone, query.getPhone() == null ? null : query.getPhone().strip())
                .eq(query.getStatus() != null, User::getStatus, query.getStatus())
                .orderByDesc(User::getCreateTime);

        if (org.springframework.util.StringUtils.hasText(query.getRole())) {
            String role = query.getRole().strip();
            if ("ADMIN".equals(role)) wrapper.in(User::getRole, "ADMIN", "TENANT_ADMIN", "INSTITUTION_ADMIN");
            else wrapper.eq(User::getRole, role);
        }

        if (org.springframework.util.StringUtils.hasText(query.getUserType())) {
            String type = query.getUserType().strip();
            switch (type) {
                case "INSTITUTION" -> wrapper.in(User::getUserType,
                        "INSTITUTION", "admin", "INSTITUTION_ADMIN", "INSTITUTION_TEACHER", "STUDENT");
                case "INDEPENDENT" -> wrapper.in(User::getUserType,
                        "INDEPENDENT", "INDEPENDENT_STUDENT", "INDEPENDENT_TEACHER");
                default -> wrapper.eq(User::getUserType, type);
            }
        }

        Page<User> page = new Page<>(query.getPageNum(), query.getPageSize());
        Page<User> result = this.page(page, wrapper);
        List<UserVO> voList = result.getRecords().stream().map(this::toVO).collect(Collectors.toList());

        var tenantIds = voList.stream().map(UserVO::getTenantId)
                .filter(id -> id != null && id > 0).distinct().toList();
        if (!tenantIds.isEmpty()) {
            var names = new java.util.HashMap<Long, String>();
            for (Tenant tenant : tenantMapper.selectBatchIds(tenantIds)) {
                names.put(tenant.getId(), tenant.getTenantName());
            }
            voList.forEach(user -> user.setTenantName(names.get(user.getTenantId())));
        }

        fillTeacherInfo(voList);
        fillStudentInfo(voList);

        PageResult<UserVO> pageResult = new PageResult<>();
        pageResult.setRecords(voList);
        pageResult.setTotal(result.getTotal());
        return pageResult;
    }

    // ==================== VO ====================

    private UserVO toVO(User user) {
        UserVO vo = new UserVO();
        vo.setRegistrationSource(user.getRegistrationSource());
        vo.setId(user.getId()); vo.setUserNo(user.getUserNo()); vo.setUserName(user.getUserName());
        vo.setPhone(user.getPhone()); vo.setEmail(user.getEmail()); vo.setGender(user.getGender());
        vo.setIdCard(user.getIdCard()); vo.setBirthday(user.getBirthday());
        vo.setAddress(user.getAddress());
        vo.setStatus(user.getStatus()); vo.setUserType(user.getUserType()); vo.setRole(user.getRole());
        vo.setTenantId(user.getTenantId()); vo.setLastLoginTime(user.getLastLoginTime());
        vo.setLastLoginIp(user.getLastLoginIp()); vo.setLoginCount(user.getLoginCount());
        vo.setCreateTime(user.getCreateTime()); vo.setUpdateTime(user.getUpdateTime());

        if ("TEACHER".equals(user.getRole())) fillTeacherVO(vo, user.getId());
        if ("STUDENT".equals(user.getRole())) fillStudentVO(vo, user.getId());

        return vo;
    }

    private void fillTeacherVO(UserVO vo, Long userId) {
        TeacherInfo info = teacherInfoMapper.selectOne(new LambdaQueryWrapper<TeacherInfo>().eq(TeacherInfo::getUserId, userId));
        if (info != null) {
            vo.setSubject(info.getSubject()); vo.setBaseSalary(info.getBaseSalary());
            vo.setStudentCount(info.getStudentCount()); vo.setCourseCount(info.getCourseCount());
            vo.setJoinTime(info.getJoinTime());
        }
    }

    private void fillStudentVO(UserVO vo, Long userId) {
        StudentInfo si = studentInfoMapper.selectOne(new LambdaQueryWrapper<StudentInfo>().eq(StudentInfo::getUserId, userId));
        if (si != null) {
            vo.setGrade(si.getGrade()); vo.setAddress(si.getAddress()); vo.setJoinTime(si.getJoinTime());
        }
    }

    private void fillTeacherInfo(List<UserVO> voList) {
        List<Long> ids = voList.stream().filter(u -> "TEACHER".equals(u.getRole())).map(UserVO::getId).collect(Collectors.toList());
        if (ids.isEmpty()) return;
        Map<Long, TeacherInfo> map = teacherInfoMapper.selectList(new LambdaQueryWrapper<TeacherInfo>().in(TeacherInfo::getUserId, ids))
                .stream().collect(Collectors.toMap(TeacherInfo::getUserId, t -> t));
        voList.forEach(vo -> {
            TeacherInfo info = map.get(vo.getId());
            if (info != null) {
                vo.setSubject(info.getSubject()); vo.setBaseSalary(info.getBaseSalary());
                vo.setStudentCount(info.getStudentCount()); vo.setCourseCount(info.getCourseCount());
                vo.setJoinTime(info.getJoinTime());
            }
        });
    }

    private void fillStudentInfo(List<UserVO> voList) {
        List<Long> ids = voList.stream().filter(u -> "STUDENT".equals(u.getRole())).map(UserVO::getId).collect(Collectors.toList());
        if (ids.isEmpty()) return;
        Map<Long, StudentInfo> map = studentInfoMapper.selectList(new LambdaQueryWrapper<StudentInfo>().in(StudentInfo::getUserId, ids))
                .stream().collect(Collectors.toMap(StudentInfo::getUserId, t -> t));
        voList.forEach(vo -> {
            StudentInfo si = map.get(vo.getId());
            if (si != null) { vo.setGrade(si.getGrade()); vo.setAddress(si.getAddress()); vo.setJoinTime(si.getJoinTime()); }
        });
    }

    // ==================== 预处理 ====================

    private void generateUserNoIfNeeded(User entity) { if (entity.getUserNo() == null || entity.getUserNo().isEmpty()) entity.setUserNo(generateUserNo()); }
    private void encodePasswordIfNeeded(User entity) { if (entity.getPassword() != null && !entity.getPassword().startsWith("$2a$")) entity.setPassword(passwordEncoder.encode(entity.getPassword())); }

    private void inferRoleIfNeeded(User entity) {
        if (entity.getRole() == null && entity.getTeacherInfo() != null) entity.setRole("TEACHER");
    }

    // ==================== 租户 ====================

    private void resolveTenantId(User user) {
        if (user.getUserType() == null || user.getUserType().isEmpty()) throw new BusinessException("用户类型不能为空");
        switch (user.getUserType()) {
            case "INSTITUTION":
                user.setTenantId(staffAccess.targetTenant(user.getTenantId())); break;
            case "INDEPENDENT": user.setTenantId(null); break;
            case "SAAS_ADMIN": user.setTenantId(0L); break;
            default: throw new BusinessException("未知的用户类型: " + user.getUserType());
        }
    }

    private void handleIndependentUser(User user) { if ("INDEPENDENT".equals(user.getUserType())) { user.setTenantId(user.getId()); super.updateById(user); } }

    // ==================== 教师扩展 ====================

    private void handleTeacherInfo(User user) {
        if (!"TEACHER".equals(user.getRole())) return;
        TeacherInfo info = user.getTeacherInfo() != null ? user.getTeacherInfo() : new TeacherInfo();
        info.setUserId(user.getId()); info.setTenantId(user.getTenantId());
        info.setJoinTime(LocalDateTime.now()); info.setCreateTime(LocalDateTime.now()); info.setUpdateTime(LocalDateTime.now());
        if (info.getBaseSalary() == null) info.setBaseSalary(0);
        if (info.getStudentCount() == null) info.setStudentCount(0);
        if (info.getCourseCount() == null) info.setCourseCount(0);
        teacherInfoMapper.insert(info);
    }

    private void updateTeacherInfoIfNeeded(User user) {
        if (!"TEACHER".equals(user.getRole()) || user.getTeacherInfo() == null) return;
        TeacherInfo input = user.getTeacherInfo();
        TeacherInfo exist = teacherInfoMapper.selectOne(new LambdaQueryWrapper<TeacherInfo>().eq(TeacherInfo::getUserId, user.getId()));
        if (exist != null) {
            if (input.getSubject() != null) exist.setSubject(input.getSubject());
            if (input.getBaseSalary() != null) exist.setBaseSalary(input.getBaseSalary());
            exist.setUpdateTime(LocalDateTime.now()); teacherInfoMapper.updateById(exist);
        } else { handleTeacherInfo(user); }
    }

    // ==================== 学生扩展 ====================

    private void handleStudentInfo(User user) {
        if (!"STUDENT".equals(user.getRole())) return;
        StudentInfo si = new StudentInfo();
        si.setUserId(user.getId()); si.setGrade(user.getGrade());
        si.setAddress(user.getAddress()); si.setJoinTime(LocalDateTime.now());
        si.setTenantId(user.getTenantId());
        studentInfoMapper.insert(si);
    }

    // ==================== 角色 ====================

    private void assignRoles(Long userId, List<Long> roleIds) {
        if (roleIds.contains(null)) throw new BusinessException("请选择有效角色");
        var ids = roleIds.stream().distinct().sorted().toList();
        var roles = roleMapper.selectList(new LambdaQueryWrapper<com.ai.learning.modules.role.entity.Role>()
                .in(com.ai.learning.modules.role.entity.Role::getId, ids)
                .orderByAsc(com.ai.learning.modules.role.entity.Role::getId).last("FOR UPDATE"));
        if (roles.size() != ids.size()) throw new BusinessException("角色不存在或已删除");
        for (Long id : ids) {
            UserRole link = new UserRole();
            link.setUserId(userId);
            link.setRoleId(id);
            userRoleMapper.insert(link);
        }
    }
    private void updateRoles(Long userId, List<Long> roleIds) { userRoleMapper.delete(new LambdaQueryWrapper<UserRole>().eq(UserRole::getUserId, userId)); if (roleIds != null && !roleIds.isEmpty()) assignRoles(userId, roleIds); }

    // ==================== 工具 ====================

    private String generateUserNo() { String no; do { no = "U" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(); } while (lambdaQuery().eq(User::getUserNo, no).exists()); return no; }
}