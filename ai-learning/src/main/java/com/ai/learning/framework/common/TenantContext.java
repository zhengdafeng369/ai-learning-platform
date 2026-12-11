package com.ai.learning.framework.common;

public class TenantContext {

    private static final ThreadLocal<Long> TENANT_HOLDER = new ThreadLocal<>();
    private static final ThreadLocal<String> TENANT_NAME_HOLDER = new ThreadLocal<>();

    public static void setTenantId(Long tenantId) {
        TENANT_HOLDER.set(tenantId);
    }

    public static boolean isPlatformAdmin() {
        return "SUPER_ADMIN".equals(getTenantName());
    }

    public static Long getTenantId() {
        return TENANT_HOLDER.get();
    }

    public static void setTenantName(String tenantName) {
        TENANT_NAME_HOLDER.set(tenantName);
    }

    public static String getTenantName() {
        return TENANT_NAME_HOLDER.get();
    }

    public static void clear() {
        TENANT_HOLDER.remove();
        TENANT_NAME_HOLDER.remove();
    }

    public static String getUserContext() {
        Long tenantId = getTenantId();
        String tenantName = getTenantName();
        if (tenantId != null) {
            return "[tenantId:" + tenantId + "] ";
        }
        if (tenantName != null) {
            return "[tenantName:" + tenantName + "] ";
        }
        return "";
    }
}