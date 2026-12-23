package com.ai.learning.framework.config;

import com.ai.learning.framework.filter.JwtAuthenticationFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;

/**
 * Spring Security 配置：无状态 JWT 会话、CORS 白名单与路径级角色规则。
 * <p>
 * 请求链路中的第三环：先用白名单放行公开接口，再进入 {@code JwtAuthenticationFilter} 完成身份与权益判定，
 * 最后由本类的 antMatchers 规则按角色裁决。两点必须注意：
 * <ul>
 *   <li>antMatchers 自上而下先匹配先生效，新增规则要插在合适位置，被前面的通配规则覆盖就等于没写；</li>
 *   <li>这里只区分角色粗粒度权限，具体资源归属（是否属于本机构、本人）仍要在 Service 层校验。</li>
 * </ul>
 * 未认证统一回 401、越权回 403，错误体为 {@code {"code":...,"message":...}}，便于前端区分登录失效与无权限。
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Autowired
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    /**
     * 不需要认证的公开接口
     */
    private static final String[] PERMIT_ALL_URLS = {
            "/api/auth/login",
            // 登出必须幂等：本地登录态已清或 token 已过期时也要能成功返回，不能把用户卡在 401。
            "/api/auth/logout",
            "/api/practice/events/stream",
            "/api/auth/register",
            "/api/auth/registration-sms-required", "/api/auth/student-registration-enabled", "/api/auth/student-invite", "/api/auth/sms/code", "/api/auth/password-reset/sms",
            "/api/auth/tenant/list",
            "/api/tenant/register", "/api/tenant/register/status",
            "/api/tenant/check-code",
            "/api/public/**",
            "/swagger-ui/**",
            "/v3/api-docs/**",
            "/doc.html",
            "/error"
    };

    public static final String[] ALLOWED_ORIGINS = {
                "http://localhost:5173",
                "http://localhost:5174",
                "http://localhost:5175",
                "http://[::1]:5175",
                "http://localhost:3000",
                "http://127.0.0.1:5173",
                "http://127.0.0.1:5174",
                "http://127.0.0.1:5175"
    };

    private static final String[] MANAGERS = {"SUPER_ADMIN", "INSTITUTION_ADMIN"};
    private static final String[] STAFF = {"SUPER_ADMIN", "INSTITUTION_ADMIN", "TEACHER"};

    /**
     * 构建安全过滤器链：关闭 CSRF、开启 CORS、禁用服务端会话，并把 JWT 过滤器插到用户名密码过滤器之前。
     *
     * @param http Spring Security 构建入口
     * @return 安全过滤器链
     * @throws Exception 构建失败时抛出
     */
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                // 1. 关闭CSRF
                .csrf().disable()

                // 2. CORS 配置（必须在 authorizeRequests 之前）
                .cors().configurationSource(corsConfigurationSource())
                .and()

                // 3. 无状态会话
                .sessionManagement().sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                .and()

                // 4. 权限配置
                .authorizeRequests()
                .antMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                .antMatchers(PERMIT_ALL_URLS).permitAll()
                .antMatchers("/api/saas/**", "/api/role/**", "/api/user/add", "/api/user/update",
                        "/api/user/detail", "/api/user/delete", "/api/user/page", "/api/user/roleList")
                        .hasAuthority("SUPER_ADMIN")
                .antMatchers("/api/institution/profile", "/api/institution/profile/**").hasAuthority("INSTITUTION_ADMIN")
                .antMatchers("/api/knowledge/directory", "/api/knowledge/directory/**").hasAuthority("SUPER_ADMIN")
                .antMatchers(HttpMethod.GET, "/api/knowledge/**").authenticated()
                .antMatchers("/api/knowledge/**").hasAuthority("SUPER_ADMIN")
                .antMatchers("/api/independent-teacher-invites/roster").hasAuthority("TEACHER")
                .antMatchers("/api/independent-teacher-invites/**").hasAuthority("STUDENT")
                .antMatchers("/api/billing/me", "/api/billing/recharge/mine", "/api/billing/recharge/mine/**").authenticated()
                .antMatchers(HttpMethod.GET, "/api/billing/members").hasAnyAuthority(MANAGERS)
                .antMatchers(HttpMethod.PUT, "/api/course/schedule/mine/*/leave").hasAuthority("STUDENT")
                .antMatchers("/api/billing/**").hasAuthority("SUPER_ADMIN")
                .antMatchers("/api/teacher/**",
                        "/api/course/schedule/payroll/**").hasAnyAuthority(MANAGERS)
                .antMatchers(HttpMethod.GET, "/api/student/**", "/api/class-record/**").hasAnyAuthority(STAFF)
                .antMatchers("/api/student/class/**").hasAnyAuthority(MANAGERS)
                .antMatchers(HttpMethod.PUT, "/api/class-record/*/leave").authenticated()
                .antMatchers("/api/class-record/**").hasAnyAuthority(STAFF)
                .antMatchers("/api/student/**").hasAnyAuthority(MANAGERS)
                .antMatchers("/question/**", "/examResult/**", "/studentUpload/**", "/courseStudent/**",
                        "/teacherClass/**", "/attendanceRecord/**", "/learningFeedback/**", "/studentAnswer/**",
                        "/examActivity/**", "/knowledgeMastery/**", "/userRole/**",
                        "/studentParent/**", "/teacherStudent/**", "/course/**", "/exercisePaper/**")
                        .hasAuthority("SUPER_ADMIN")
                .anyRequest().authenticated()
                .and()

                // 5. 未认证返回 401、无权限返回 403，便于前端区分“登录失效”与“越权”
                .exceptionHandling()
                .authenticationEntryPoint((request, response, ex) ->
                        writeError(response, 401, "登录已失效，请重新登录"))
                .accessDeniedHandler((request, response, ex) ->
                        writeError(response, 403, "当前账号无权执行此操作"))
                .and()

                // 6. JWT过滤器
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    private static void writeError(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":" + status + ",\"message\":\"" + message + "\"}");
    }

    /**
     * CORS 跨域配置（关键：允许前端地址）
     *
     * <p>仅放行 {@link #ALLOWED_ORIGINS} 中列出的本地开发地址，生产环境部署新域名时必须同步追加，
     * 否则浏览器会直接拦截预检请求。允许携带凭证，所以不能改成通配 {@code *}。</p>
     *
     * @return 全局生效的 CORS 配置源
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();

        // 允许的前端地址
        config.setAllowedOrigins(Arrays.asList(ALLOWED_ORIGINS));

        // 允许的请求方法
        config.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS"));

        // 允许的请求头
        config.setAllowedHeaders(Arrays.asList("*"));

        // 允许携带凭证
        config.setAllowCredentials(true);

        // 预检请求缓存时间
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    /**
     * 密码哈希器：注册与新改密码统一走 BCrypt（自带盐值，不可逆），禁止改为 MD5/SHA 等快速摘要。
     *
     * @return BCrypt 编码器
     */
    @Bean
    public BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}