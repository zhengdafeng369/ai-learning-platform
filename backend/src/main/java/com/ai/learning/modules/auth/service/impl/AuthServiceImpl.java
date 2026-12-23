package com.ai.learning.modules.auth.service.impl;

import com.ai.learning.modules.auth.service.RegistrationSource;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.util.JwtUtil;
import com.ai.learning.modules.auth.dto.LoginDTO;
import com.ai.learning.modules.auth.service.LoginPhone;
import com.ai.learning.modules.auth.service.AuthService;
import com.ai.learning.modules.auth.vo.LoginVO;
import com.ai.learning.modules.auth.vo.TenantOptionVO;
import com.ai.learning.modules.tenant.entity.Tenant;
import com.ai.learning.modules.tenant.mapper.TenantMapper;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 认证服务实现：账号落库与登录发 token。
 *
 * <p>角色归一在这里完成：入库只保留 ADMIN / TEACHER / STUDENT 三种角色，机构归属与独立用户
 * 通过 userType（INSTITUTION / INDEPENDENT_TEACHER / INDEPENDENT_STUDENT）区分。
 * 独立用户没有真实机构，tenantId 用自身 ID 占位，因此后续所有按 tenant_id 的隔离对独立用户同样生效。
 * 登录时会校验所属机构状态、写登录轨迹并登记 Redis 会话（改密或停用后旧 token 立即失效）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private final com.ai.learning.modules.tenant.service.InstitutionCapacity capacity;
    private final UserMapper userMapper;
    private final TenantMapper tenantMapper;  // ← 新增：租户Mapper
    private final PasswordEncoder passwordEncoder;
    private final com.ai.learning.modules.auth.service.AuthSessions sessions;
    private final String dummyHash = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder()
            .encode(java.util.UUID.randomUUID().toString());
    private final com.ai.learning.modules.dashboard.DashboardService dashboard;
    private final JwtUtil jwtUtil;
    private final com.ai.learning.modules.permissions.StudentAccess studentAccess;

    /**
     * 用户注册（加入已有机构 或 注册为独立用户）
     * 注意：机构创建由 SaaS 管理端的 TenantService.create() 完成
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void register(User user) {
        log.info("用户注册：userName={}, role={}, tenantId={}",
                user.getUserName(), user.getRole(), user.getTenantId());

        user.setPhone(LoginPhone.require(user.getPhone()));

        // 2. 根据角色处理
        String role = user.getRole();

        if ("INSTITUTION_TEACHER".equals(role) || "INSTITUTION_ADMIN".equals(role) || "STUDENT".equals(role)) {
            // ========== 加入已有机构 ==========
            if (user.getTenantId() == null || user.getTenantId() == 0) {
                throw new BusinessException("请选择要加入的机构");
            }

            Tenant tenant = tenantMapper.selectById(user.getTenantId());
            if (tenant == null) {
                throw new BusinessException("所选机构不存在");
            }
            if (tenant.getStatus() != 1) {
                throw new BusinessException("该机构已被禁用或已到期");
            }

            user.setUserType("STUDENT".equals(role) ? "INSTITUTION" : role);
            // 统一角色名称
            if ("INSTITUTION_ADMIN".equals(role)) user.setRole("ADMIN");
            else if ("INSTITUTION_TEACHER".equals(role)) user.setRole("TEACHER");
            else user.setRole("STUDENT");

        } else if ("INDEPENDENT_TEACHER".equals(role)) {
            // ========== 独立教师 ==========
            user.setTenantId(null); // 先null，保存后用userId回填
            user.setUserType("INDEPENDENT_TEACHER");
            user.setRole("TEACHER");

        } else if ("INDEPENDENT_STUDENT".equals(role)) {
            // ========== 独立学生 ==========
            user.setTenantId(null);
            user.setUserType("INDEPENDENT_STUDENT");
            user.setRole("STUDENT");

        } else {
            throw new BusinessException("无效的用户角色：" + role);
        }

        user.setRegistrationSource(RegistrationSource.LOGIN_PAGE);

        // 3. 保存用户
        user.setPassword(passwordEncoder.encode(user.getPassword()));
        user.setStatus((byte) 1);
        user.setDeleted(false);
        capacity.requireSeat(user.getTenantId(), user.getRole(), user.getStatus() == null ? null : user.getStatus().intValue());
        userMapper.insert(user);

        // 4. 独立用户：用 userId 回填 tenantId
        if ("INDEPENDENT_TEACHER".equals(user.getUserType())
                || "INDEPENDENT_STUDENT".equals(user.getUserType())) {
            user.setTenantId(user.getId());
            userMapper.updateById(user);
        }

        log.info("用户注册成功：{}（ID: {}, 机构ID: {}, 类型: {}）",
                user.getUserName(), user.getId(), user.getTenantId(), user.getUserType());
    }

    /**
     * 登录：手机号 + 密码校验通过后签发 JWT 并登记会话。
     *
     * <p>调用方（AuthController）已完成 IP 限流与手机号格式校验，本方法会再校验一次手机号格式。
     * 账号不存在时用一个固定的假哈希做一次等价耗时的比对，避免通过响应时间判断手机号是否注册。
     * 副作用：更新最近登录时间/IP/登录次数、写 Redis 会话、记录登录日志。非独立用户登录时若机构被禁用则拒绝。
     *
     * @return token 与账号上下文；tenantName 对无机构的平台账号返回「系统管理」
     * @throws BusinessException 凭据错误、账号停用、所属机构不存在或被禁用
     */
    @Override
    public LoginVO login(LoginDTO dto) {


        // 1. 查询用户
        User user = userMapper.selectOne(
                new LambdaQueryWrapper<User>()
                        .eq(User::getPhone, LoginPhone.require(dto.getPhone()))
                        .eq(dto.getExpectedUserId() != null, User::getId, dto.getExpectedUserId())
        );

        boolean passwordMatches = passwordEncoder.matches(dto.getPassword(), user == null ? dummyHash : user.getPassword());
        if (!passwordMatches || user == null || !Byte.valueOf((byte) 1).equals(user.getStatus())) {
            throw new BusinessException("手机号或密码不正确");
        }
        // 凭据校验通过后再判断学生端三级开关（A > B > C），避免未授权请求探测账号是否存在
        studentAccess.requireAllowed(user.getId(), user.getRole(), user.getTenantId());

        // 4. 检查所属机构状态
        Long tenantId = user.getTenantId();
        String tenantName = "系统管理";
        if (tenantId != null && tenantId > 0
                && (user.getUserType() == null || !user.getUserType().startsWith("INDEPENDENT_"))) {
            Tenant tenant = tenantMapper.selectById(tenantId);
            if (tenant == null) {
                throw new BusinessException("所属机构不存在");
            }
            if (tenant.getStatus() != null && tenant.getStatus() == 0) {
                throw new BusinessException("所属机构已被禁用");
            }
            tenantName = tenant.getTenantName();
        }

        // 5. 更新登录信息
        User updateUser = new User();
        updateUser.setId(user.getId());
        var loginTime = LocalDateTime.now(com.ai.learning.modules.dashboard.DashboardService.ZONE);
        updateUser.setLastLoginTime(loginTime);
        String clientIp = getClientIp();
        updateUser.setLastLoginIp(clientIp);
        updateUser.setLoginCount((user.getLoginCount() == null ? 0 : user.getLoginCount()) + 1);
        userMapper.updateById(updateUser);

        // 6. 生成 JWT Token
        String token = jwtUtil.createToken(
                user.getId(),
                user.getTenantId(),
                user.getRole()
        );

        sessions.create(token, user.getId(), user.getPassword());

        dashboard.recordLogin(user.getId(), user.getTenantId(), loginTime, clientIp);

        // 8. 返回登录结果
        LoginVO vo = LoginVO.builder()
                .token(token)
                .userId(user.getId())
                .userName(user.getUserName())
                .role(user.getRole())
                .userType(user.getUserType())
                .tenantId(user.getTenantId())
                .tenantName(tenantName)
                .build();

        log.info("用户登录成功：{}，机构：{}（ID: {}）", user.getUserName(), tenantName, tenantId);
        return vo;
    }

    private String getClientIp() {
        var attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes servlet ? servlet.getRequest().getRemoteAddr() : null;
    }

    /**
     * 登出：仅吊销当前 token 对应的会话记录，不影响同账号在其他终端上的登录。
     */
    @Override
    public void logout(String token) {
        sessions.revoke(token);
    }

    /**
     * 活跃续期：前端在真实用户操作后调用，刷新会话的闲置计时；轮询类请求不走这里。
     */
    @Override
    public void touch(String token) {
        sessions.touch(token);
    }

    /**
     * 注册页的机构下拉数据：只查状态正常的机构，且只回填 ID 与名称（不暴露地址、联系方式等）。
     */
    @Override
    public List<TenantOptionVO> getActiveTenantList() {
        List<Tenant> tenants = tenantMapper.selectList(
                new LambdaQueryWrapper<Tenant>()
                        .eq(Tenant::getStatus, 1)  // 只查正常状态的机构
                        .orderByDesc(Tenant::getCreateTime)
        );
        return tenants.stream().map(tenant -> {
            TenantOptionVO vo = new TenantOptionVO();
            vo.setId(tenant.getId());
            vo.setTenantName(tenant.getTenantName());
            return vo;
        }).collect(Collectors.toList());
    }
}