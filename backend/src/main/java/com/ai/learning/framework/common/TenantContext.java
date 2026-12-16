package com.ai.learning.framework.common;

/**
 * 请求级上下文（ThreadLocal）：保存当前请求的租户 ID 与角色标识，供 Service 与 MyBatis 租户插件读取。
 * <p>
 * 写入方是 {@code JwtAuthenticationFilter}（认证成功后写入，请求结束在 finally 中清理），
 * 业务代码不应自行设置，否则会破坏租户隔离。
 * <p>
 * 注意两点：
 * <ul>
 *   <li>名字虽然叫 tenantName，实际存放的是 JWT 中的角色字符串（SUPER_ADMIN / TENANT_ADMIN / TEACHER / STUDENT），
 *       {@link #isPlatformAdmin()} 正是据此判定平台管理员；</li>
 *   <li>依赖线程绑定的 ThreadLocal，异步线程或线程池复用时必须显式传递与清理，否则会串租户。</li>
 * </ul>
 */
public class TenantContext {

    private static final ThreadLocal<Long> TENANT_HOLDER = new ThreadLocal<>();
    private static final ThreadLocal<String> TENANT_NAME_HOLDER = new ThreadLocal<>();

    /**
     * 绑定当前请求所属租户 ID；超管请求可能为 null，表示不做租户过滤。
     *
     * @param tenantId 租户 ID
     */
    public static void setTenantId(Long tenantId) {
        TENANT_HOLDER.set(tenantId);
    }

    /**
     * 判断当前请求是否平台（超级）管理员。
     *
     * @return 角色标识为 SUPER_ADMIN 时返回 true，其余情况（含未认证）返回 false
     */
    public static boolean isPlatformAdmin() {
        return "SUPER_ADMIN".equals(getTenantName());
    }

    /**
     * 获取当前请求所属租户 ID。
     *
     * @return 租户 ID；未认证或平台级请求可能为 null
     */
    public static Long getTenantId() {
        return TENANT_HOLDER.get();
    }

    /**
     * 绑定当前请求的角色标识（方法名为历史命名，存的不是租户名称）。
     *
     * @param tenantName 角色标识，如 SUPER_ADMIN、TENANT_ADMIN、TEACHER、STUDENT
     */
    public static void setTenantName(String tenantName) {
        TENANT_NAME_HOLDER.set(tenantName);
    }

    /**
     * 获取当前请求的角色标识。
     *
     * @return 角色字符串；未认证时为 null
     */
    public static String getTenantName() {
        return TENANT_NAME_HOLDER.get();
    }

    /**
     * 清理当前线程的上下文，避免线程被复用后残留上一个请求的身份。
     */
    public static void clear() {
        TENANT_HOLDER.remove();
        TENANT_NAME_HOLDER.remove();
    }

    /**
     * 生成日志用的上下文前缀，优先使用租户 ID，其次退化为角色标识。
     *
     * @return 形如 {@code [tenantId:1] } 的前缀；两者都为空时返回空字符串
     */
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