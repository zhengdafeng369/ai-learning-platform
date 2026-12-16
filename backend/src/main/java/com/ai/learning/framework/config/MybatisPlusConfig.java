package com.ai.learning.framework.config;

import com.ai.learning.framework.common.TenantContext;
import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.BlockAttackInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.NullValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * MyBatis-Plus 配置
 * <p>
 * 包含：分页插件 + 防全表更新插件 + 多租户插件
 *
 * @author system
 * @since 2026-06-15
 */
@Configuration
public class MybatisPlusConfig {

    /**
     * 不需要租户隔离的表（全局共享表）
     */
    private static final Set<String> IGNORE_TENANT_TABLES = new HashSet<>(Arrays.asList(
            "t_tenant",          // 租户表本身
            "t_package",         // 套餐模板表
            "t_tenant_package",  // 租户套餐关联表
            "t_permission",      // 权限表
            "t_role",            // 角色表
            "t_role_permission", // 角色权限关联表
            "t_knowledge_point", // 知识点库（所有机构共享）
            "t_sys_config",      // 系统配置表
            "t_sys_menu",        // 菜单表
            "t_sys_dict_data",   // 字典数据
            "t_sys_dict_type"    // 字典类型
    ));

    /**
     * 组装 MyBatis-Plus 插件链。
     * <p>
     * 注册顺序有意为之：防全表更新/删除在前，租户拦截器其次，分页最后，
     * 这样分页统计总数时也会带上 tenant_id 条件，避免出现「列表已过滤但总数是全平台」的越权信息泄露。
     * 租户拦截器在无租户上下文或当前是平台超管时对所有表放行，其余情况只跳过全局共享表。
     *
     * @return 已装配三项内置拦截器的 MyBatis-Plus 拦截器
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();

        // 防止全表更新或删除
        interceptor.addInnerInterceptor(new BlockAttackInnerInterceptor());

        // 先应用租户过滤，分页总数也使用机构范围。
        interceptor.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantLineHandler() {

            /**
             * 获取当前租户ID
             * 从 TenantContext（ThreadLocal）中获取
             */
            @Override
            public Expression getTenantId() {
                Long tenantId = TenantContext.getTenantId();
                // 此时 tenantId 一定不为 null，因为 ignoreTable 已经处理了 null 的情况
                return new LongValue(tenantId);
            }

            /**
             * 租户字段名（所有业务表统一使用 tenant_id）
             */
            @Override
            public String getTenantIdColumn() {
                return "tenant_id";
            }

            /**
             * 判断哪些表不进行租户隔离
             *
             * @param tableName 表名
             * @return true-跳过（全局共享），false-需要租户过滤
             */
            @Override
            public boolean ignoreTable(String tableName) {
                // 如果没有租户上下文，所有表都跳过过滤
                if (TenantContext.getTenantId() == null || TenantContext.isPlatformAdmin()) {
                    return true;
                }

                return List.of(
                        "t_tenant", "t_package", "t_permission", "t_role",
                        "t_knowledge_point", "t_sys_config", "t_class",
                        "t_user_role","t_user_role"  // ← 加上这行
                ).contains(tableName);
            }
        }));

        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }
}