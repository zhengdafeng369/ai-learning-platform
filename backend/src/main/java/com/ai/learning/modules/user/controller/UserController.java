package com.ai.learning.modules.user.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.billing.BillingService;
import com.ai.learning.modules.auth.service.AuthSessions;
import com.ai.learning.modules.auth.service.RegistrationRules;
import javax.validation.constraints.Email;
import javax.validation.constraints.Size;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.ai.learning.framework.util.PageUtils;
import com.ai.learning.modules.role.entity.Role;
import com.ai.learning.modules.role.service.RoleService;
import com.ai.learning.modules.role.vo.RoleVO;
import com.ai.learning.modules.teacher.entity.TeacherInfo;
import com.ai.learning.modules.teacher.mapper.TeacherInfoMapper;
import com.ai.learning.modules.user.convert.UserConvert;
import com.ai.learning.modules.user.dto.ChangePasswordDTO;
import com.ai.learning.modules.user.dto.UserDTO;
import com.ai.learning.modules.user.dto.UserQueryDTO;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.query.UserQueryParam;
import com.ai.learning.modules.user.service.UserService;
import com.ai.learning.modules.user.vo.UserVO;
import com.ai.learning.modules.userRole.entity.UserRole;
import com.ai.learning.modules.userRole.mapper.UserRoleMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 用户账号维护接口，分两类用法：
 * <ul>
 *   <li>个人自助：当前登录人改自己的个人资料、头像手机绑定状态、修改密码，账号取自登录态；</li>
 *   <li>平台管理：新增/修改/删除/分页/详情/角色下拉，全部要求平台超级管理员（其它角色调用直接报错）。</li>
 * </ul>
 *
 * <p>注意：本控制器不提供机构内成员管理（那是 student / teacher 模块），也不做租户隔离过滤，
 * 依赖查询条件与平台管理员身份本身。修改密码成功后会吊销当前 token，需要重新登录。
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/user")
@Tag(name = "用户基础表")
public class UserController extends BaseController {

    private final UserService userService;
    private final RoleService roleService;          // 新增依赖
    private final UserRoleMapper userRoleMapper;    // 新增依赖
    private final TeacherInfoMapper teacherInfoMapper; // 新增依赖
    private final BillingService account;
    private final com.ai.learning.modules.tenant.mapper.TenantMapper tenantMapper;
    private final AuthSessions sessions;
    /**
     * 个人资料编辑表单。email/address 任何人都可改；gender/birthday/idCard 只有机构管理员可补填，
     * 且三者必须与身份证号互相一致。
     */
    public record Profile(@Email @Size(max = 100) String email,
                          @Size(max = 255) String address, Byte gender, LocalDate birthday,
                          @Size(max = 18) String idCard) {
        public Profile(String email, String address) {
            this(email, address, null, null, null);
        }
    }

    private final com.ai.learning.modules.auth.service.AccountRecovery recovery;

    /**
     * 换绑手机号请求体：password 用于证明是本人，code 为新手机号收到的验证码。
     */
    public record PhoneBinding(String phone, String password, String code) {}

    /**
     * 当前账号的手机号是否已经通过短信验证（决定前端是否允许走短信找回密码）。
     */
    @GetMapping("/login-phone")
    public Result<Boolean> loginPhoneStatus() {
        return success(recovery.phoneVerified(account.currentUser()));
    }

    /**
     * 换绑手机第一步：校验当前密码后，向新手机号发送验证码。
     *
     * @throws BusinessException 密码不正确、手机号非法、短信服务不可用或触发限流
     */
    @PostMapping("/login-phone/code")
    public Result<Void> loginPhoneCode(@RequestBody PhoneBinding data, HttpServletRequest request) {
        recovery.sendPhoneBinding(account.currentUser(), data.phone(), data.password(), request.getRemoteAddr());
        return success();
    }

    /**
     * 换绑手机第二步：校验验证码并替换手机号（验证码一次性，新号被他账号占用会失败）。
     */
    @PostMapping("/login-phone")
    public Result<Void> verifyLoginPhone(@RequestBody PhoneBinding data, HttpServletRequest request) {
        recovery.bindPhone(account.currentUser(), data.phone(), data.password(), data.code(), request.getRemoteAddr());
        return success();
    }

    /**
     * 修改当前登录人的个人资料：邮箱与地址任何人都可改，传空字符串表示清空。
     *
     * <p>性别/生日/身份证只允许机构管理员在本入口补填（学生、教师的身份资料由建档流程维护），
     * 且三者需与身份证号一致；身份证号本身只在本次显式提交时更新，历史脏值不用于推断身份。
     *
     * @throws BusinessException 账号不存在、非机构管理员补填身份资料、性别/生日非法或与身份证不一致
     */
    @PutMapping("/profile")
    public Result<Void> updateProfile(@Valid @RequestBody Profile profile) {
        User user = userService.getById(account.currentUser());
        if (user == null) throw new BusinessException("账号不存在");
        User changes = new User();
        changes.setId(user.getId());
        changes.setEmail(profile.email() == null ? "" : profile.email().trim());
        changes.setAddress(profile.address() == null ? "" : profile.address().trim());
        if (profile.gender() != null || profile.birthday() != null || profile.idCard() != null) {
            if (!Set.of("ADMIN", "TENANT_ADMIN", "INSTITUTION_ADMIN").contains(Objects.toString(user.getRole(), "")))
                throw new BusinessException("此资料入口仅允许机构管理员补填个人身份资料");
            Byte gender = profile.gender() == null ? user.getGender() : profile.gender();
            LocalDate birthday = profile.birthday() == null ? user.getBirthday() : profile.birthday();
            if (gender != null && (gender < 0 || gender > 2)) throw new BusinessException("请选择有效的性别");
            if (birthday != null && (birthday.getYear() < 1800 || birthday.isAfter(LocalDate.now())))
                throw new BusinessException("出生日期无效");
            String suppliedCard = RegistrationRules.idCard(profile.idCard());
            String idCard = suppliedCard;
            if (idCard == null) {
                try { idCard = RegistrationRules.idCard(user.getIdCard()); }
                catch (BusinessException ignored) { /* A legacy value is not used to infer identity. */ }
            }
            if (idCard != null && idCard.matches("[1-9][0-9]{16}[0-9X]")) {
                if (suppliedCard != null) changes.setIdCard(suppliedCard);
                LocalDate cardBirthday = LocalDate.parse(idCard.substring(6, 14), DateTimeFormatter.BASIC_ISO_DATE);
                byte cardGender = (byte) (Character.digit(idCard.charAt(16), 10) % 2 == 0 ? 2 : 1);
                if (birthday != null && !birthday.equals(cardBirthday))
                    throw new BusinessException("出生日期与身份证号不一致");
                if (gender != null && gender != 0 && gender != cardGender)
                    throw new BusinessException("性别与身份证号不一致");
                birthday = cardBirthday;
                gender = cardGender;
            }
            changes.setGender(gender);
            changes.setBirthday(birthday);
        }
        userService.updateById(changes);
        return success();
    }

    private void requirePlatformAdmin() {
        if (!"SUPER_ADMIN".equals(TenantContext.getTenantName())) throw new BusinessException("仅平台管理员可管理用户");
    }
    /**
     * 新增（保存时同时分配角色）
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Boolean> add(@Validated @RequestBody UserDTO dto){
        requirePlatformAdmin();
        User entity = UserConvert.INSTANCE.toEntity(dto);
        // 使用支持角色保存的方法
        return success(userService.saveWithRoles(entity, dto.getRoleIds()));
    }

    /**
     * 修改（更新用户信息和角色）
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Boolean> update(@Validated @RequestBody UserDTO dto){
        requirePlatformAdmin();
        User entity = UserConvert.INSTANCE.toEntity(dto);
        entity.setTenantId(null);
        return success(userService.updateWithRoles(entity, dto.getRoleIds()));
    }

    /**
     * 详情（返回 UserVO，包含角色ID列表和角色名称列表）
     */
    @GetMapping("/detail")
    public Result<UserVO> detail(Long id) {
        requirePlatformAdmin();
        UserVO vo = userService.getDetail(id);

        // 填充教师扩展信息
        if ("INSTITUTION_TEACHER".equals(vo.getUserType())) {
            TeacherInfo info = teacherInfoMapper.selectOne(
                    new LambdaQueryWrapper<TeacherInfo>()
                            .eq(TeacherInfo::getUserId, id));
            if (info != null) {
                vo.setSubject(info.getSubject());
                vo.setBaseSalary(info.getBaseSalary());
                vo.setHourlyRate(info.getHourlyRate());
                vo.setStudentCount(info.getStudentCount());
                vo.setCourseCount(info.getCourseCount());
                vo.setJoinTime(info.getJoinTime());
            }
        }

        return success(vo);
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(@RequestParam Long id){
        requirePlatformAdmin();
        userService.removeById(id);
        // 同时删除角色关联
        userRoleMapper.delete(new LambdaQueryWrapper<UserRole>().eq(UserRole::getUserId, id));
        return success();
    }

    /**
     * 分页查询用户列表
     */
    @PostMapping("/page")
    @Operation(summary = "分页查询用户列表")
    public Result<PageResult<UserVO>> page(@RequestBody UserQueryDTO query) {
        requirePlatformAdmin();
        PageResult<UserVO> pageResult = userService.pageQuery(query);

        // ========== 批量填充教师扩展信息 ==========
        List<UserVO> records = pageResult.getRecords();
        if (records != null && !records.isEmpty()) {
            List<Long> teacherUserIds = records.stream()
                    .filter(u -> "INSTITUTION_TEACHER".equals(u.getUserType()))
                    .map(UserVO::getId)
                    .collect(Collectors.toList());

            if (!teacherUserIds.isEmpty()) {
                List<TeacherInfo> teacherInfos = teacherInfoMapper.selectList(
                        new LambdaQueryWrapper<TeacherInfo>()
                                .in(TeacherInfo::getUserId, teacherUserIds));

                Map<Long, TeacherInfo> infoMap = teacherInfos.stream()
                        .collect(Collectors.toMap(TeacherInfo::getUserId, t -> t));

                for (UserVO vo : records) {
                    TeacherInfo info = infoMap.get(vo.getId());
                    if (info != null) {
                        vo.setSubject(info.getSubject());
                        vo.setBaseSalary(info.getBaseSalary());
                        vo.setHourlyRate(info.getHourlyRate());
                        vo.setStudentCount(info.getStudentCount());
                        vo.setCourseCount(info.getCourseCount());
                        vo.setJoinTime(info.getJoinTime());
                    }
                }
            }
        }
        log.debug("用户列表查询完成，记录总数：{}", pageResult.getTotal());
        return success(pageResult);
    }

    /**
     * 重置密码
     */
    @PostMapping("/changePassword")
    @Operation(summary = "修改密码")
    public Result<Void> changePassword(@Valid @RequestBody ChangePasswordDTO dto, HttpServletRequest request) {
        String token = request.getHeader("Authorization");
        if (token != null && token.startsWith("Bearer ")) {
            token = token.substring(7);
        }
        userService.changePassword(account.currentUser(), dto.getOldPassword(), dto.getNewPassword());
        sessions.revoke(token);
        return success();
    }

    /**
     * 获取所有角色列表（用于分配角色）
     */
    @GetMapping("/roleList")
    @Operation(summary = "获取角色列表")
    public Result<List<RoleVO>> roleList() {
        requirePlatformAdmin();
        List<Role> roles = roleService.list();
        List<RoleVO> voList = roles.stream().map(role -> {
            RoleVO vo = new RoleVO();
            BeanUtils.copyProperties(role, vo);
            return vo;
        }).collect(Collectors.toList());
        return success(voList);
    }

    /**
     * 获取当前登录用户信息（保持原有逻辑）
     */
    @GetMapping("/info")
    @Operation(summary = "获取当前登录用户信息")
    public Result<UserVO> info() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Long)) {
            return Result.fail("未登录");
        }
        Long userId = (Long) authentication.getPrincipal();
        User user = userService.getById(userId);
        if (user == null) {
            return Result.fail("用户不存在");
        }
        UserVO vo = new UserVO();
        BeanUtils.copyProperties(user, vo);
        String card = user.getIdCard();
        vo.setIdCard(card != null && card.matches("[1-9][0-9]{16}[0-9Xx]")
                ? "**************" + card.substring(14) : null);
        String type = user.getUserType();
        if (user.getTenantId() != null && user.getTenantId() > 0 && (type == null || !type.startsWith("INDEPENDENT"))) {
            var institution = tenantMapper.selectById(user.getTenantId());
            if (institution != null) {
                vo.setTenantName(institution.getTenantName());
                if (user.getAddress() == null && "ADMIN".equals(user.getRole())
                        && com.ai.learning.modules.auth.service.RegistrationSource.INSTITUTION_APPLICATION.equals(user.getRegistrationSource())) {
                    vo.setAddress(institution.getAddress());
                }
            }
        }

        return success(vo);
    }
}