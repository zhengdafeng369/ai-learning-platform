package com.ai.learning.modules.auth.service;

import com.ai.learning.modules.auth.dto.LoginDTO;
import com.ai.learning.modules.auth.vo.LoginVO;
import com.ai.learning.modules.auth.vo.TenantOptionVO;
import com.ai.learning.modules.user.entity.User;

import java.util.List;

/**
 * 账号认证的核心能力：注册落库、登录发 token、登出吊销会话、注册页机构下拉。
 *
 * <p>不包含短信验证码、密码找回等外围流程，那部分在 AccountRecovery / PhoneChallenges；
 * 也不负责机构（租户）本身的创建，机构开通在 tenant 模块。
 */
public interface AuthService {

    /**
     * 建账号：校验手机号与角色，按角色确定租户归属与 userType，加密密码后落库。
     *
     * <p>加入机构时要求 tenantId 有效且机构未停用，并占用一个学生/教师名额；
     * 独立用户先以空 tenantId 落库，再用自身 ID 回填（独立账号的租户即自己）。
     * 注册来源统一记为登录页自助注册。
     *
     * @throws com.ai.learning.framework.exception.BusinessException 角色非法、机构不存在/停用、名额已满、手机号格式不合法
     */
    void register(User user);

    /**
     * 手机号 + 密码登录，成功返回 JWT 与账号上下文。
     *
     * <p>会更新最近登录时间/IP/次数、登记服务端会话（Redis，随 JWT 有效期）、记录登录日志。
     * 账号不存在时也执行一次等价耗时的密码比对，避免通过响应时间探测手机号是否注册。
     *
     * @throws com.ai.learning.framework.exception.BusinessException 凭据错误、账号停用、所属机构不存在或被禁用
     */
    LoginVO login(LoginDTO dto);

    /**
     * 登出：吊销指定 token 的服务端会话，使该 token 立即失效（其他会话不受影响）。
     */
    void logout(String token);

    /**
     * 活跃续期：只应由前端在真实用户操作后调用，把该 token 的服务端会话闲置计时重置。
     * 后台轮询不调用此方法，因此闲置超时后会话会自然过期，token 随之失效。
     */
    void touch(String token);

    /**
     * 注册页可选机构列表：只取正常状态机构，按创建时间倒序，仅暴露 ID 与名称。
     */
    List<TenantOptionVO> getActiveTenantList();
}
