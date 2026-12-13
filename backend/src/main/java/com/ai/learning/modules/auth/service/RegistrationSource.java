package com.ai.learning.modules.auth.service;

import com.ai.learning.framework.common.TenantContext;

/** 由服务端创建入口确定来源。机构归属或账号角色变更时保留最初的来源。 */
public final class RegistrationSource {
    public static final String LOGIN_PAGE = "LOGIN_PAGE";
    public static final String INSTITUTION_APPLICATION = "INSTITUTION_APPLICATION";
    public static final String PLATFORM_CREATED = "PLATFORM_CREATED";
    public static final String INSTITUTION_CREATED = "INSTITUTION_CREATED";

    private RegistrationSource() {}

    public static String staffCreation() {
        return TenantContext.isPlatformAdmin() ? PLATFORM_CREATED : INSTITUTION_CREATED;
    }
}
