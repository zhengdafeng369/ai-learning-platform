package com.ai.learning.modules.auth.service;

import com.ai.learning.framework.common.TenantContext;

/** 由服务端创建入口确定来源。机构归属或账号角色变更时保留最初的来源。 */
public final class RegistrationSource {
    public static final String LOGIN_PAGE = "LOGIN_PAGE";
    public static final String INSTITUTION_APPLICATION = "INSTITUTION_APPLICATION";
    public static final String PLATFORM_CREATED = "PLATFORM_CREATED";
    public static final String INSTITUTION_CREATED = "INSTITUTION_CREATED";

    private RegistrationSource() {}

    /**
     * 由平台或机构侧添加员工（教师/管理员）时使用的来源：平台管理员操作记为 PLATFORM_CREATED，
     * 机构管理员操作记为 INSTITUTION_CREATED。用于区分代建渠道。
     */
    public static String staffCreation() {
        return TenantContext.isPlatformAdmin() ? PLATFORM_CREATED : INSTITUTION_CREATED;
    }
}
