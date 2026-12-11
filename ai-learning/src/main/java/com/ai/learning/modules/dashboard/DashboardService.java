package com.ai.learning.modules.dashboard;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.billing.BillingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class DashboardService {
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate db;
    private final BillingService accounts;
    private List<RegionNetwork> regionNetworks = List.of();

    private record RegionNetwork(IpAddressMatcher matcher, String province, int bits) {}

    @Value("${OCR_REFERENCE_IP_REGIONS:}")
    void configureLoginRegions(String mapping) {
        if (mapping == null || mapping.isBlank()) return;
        try {
            var configured = new ObjectMapper().readValue(mapping, new TypeReference<java.util.Map<String, String>>() {});
            var networks = new java.util.ArrayList<RegionNetwork>();
            configured.forEach((cidr, province) -> {
                if (province == null || !province.matches("[\\p{IsHan}]{2,12}")
                        || !cidr.matches("[0-9A-Fa-f:.]+/\\d{1,3}")) return;
                try {
                    int bits = Integer.parseInt(cidr.substring(cidr.indexOf('/') + 1));
                    networks.add(new RegionNetwork(new IpAddressMatcher(cidr), province, bits));
                } catch (IllegalArgumentException e) {
                    log.warn("跳过无效的登录地区网段");
                }
            });
            regionNetworks = networks.stream()
                    .sorted(java.util.Comparator.comparingInt(RegionNetwork::bits).reversed()).toList();
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            log.warn("登录地区网段配置格式错误，地区标记为未知");
        }
    }

    private String loginRegion(String address) {
        if (address == null || !(address.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")
                || address.contains(":") && address.matches("[0-9A-Fa-f:.]+"))) return "";
        try {
            var parsed = java.net.InetAddress.getByName(address);
            if (parsed.isLoopbackAddress() || parsed.isAnyLocalAddress() || parsed.isLinkLocalAddress()) return "";
            return regionNetworks.stream().filter(network -> network.matcher().matches(parsed.getHostAddress()))
                    .map(RegionNetwork::province).findFirst().orElse("");
        } catch (java.net.UnknownHostException | IllegalArgumentException e) {
            return "";
        }
    }

    public record Point(LocalDate date, Long count) {}
    public record Activity(String kind, String name, LocalDateTime time) {}
    public record OcrUsage(String provider, long today, long period, long rejected, long unknown) {}
    public record ZxxkUsage(String action, long today, long period) {}
    public record Overview(LocalDate today, long users, long institutions, long activeToday, long courses,
                           List<Point> trend, List<Activity> activities, List<OcrUsage> ocrUsage, List<ZxxkUsage> zxxkUsage) {}

    public void recordLogin(Long userId, Long tenant, LocalDateTime time, String clientIp) {
        db.update("""
                INSERT IGNORE INTO t_dashboard_login_day (user_id, login_day, tenant_id, first_login_at)
                VALUES (?, ?, ?, ?)
                """, userId, time.toLocalDate(), tenant, time);
        try {
            db.update("""
                    INSERT INTO t_login_region_day (user_id, login_day, region, tenant_id, last_login_at)
                    VALUES (?, ?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE last_login_at=GREATEST(last_login_at, VALUES(last_login_at))
                    """, userId, time.toLocalDate(), loginRegion(clientIp), tenant == null ? 0L : tenant, time);
        } catch (DataAccessException e) {
            log.warn("登录地区记录未写入，检查地区统计迁移，异常类型={}", e.getClass().getSimpleName());
        }
    }

    public Overview overview(int days) {
        if (days != 7 && days != 30) throw new BusinessException("请选择近 7 天或近 30 天");
        Long user = accounts.currentUser();
        Long tenant = TenantContext.getTenantId();
        boolean platform = TenantContext.isPlatformAdmin();
        boolean manager = List.of("ADMIN", "TENANT_ADMIN", "INSTITUTION_ADMIN")
                .contains(String.valueOf(TenantContext.getTenantName())) && tenant != null && tenant > 0;
        String audience = platform ? "1 = 1" : manager ? "u.tenant_id = ?" : "u.id = ?";
        Object[] scope = platform ? new Object[0] : new Object[]{ manager ? tenant : user };
        LocalDate today = LocalDate.now(ZONE);
        LocalDate first = today.minusDays(days - 1L);
        // A freshly reset database has no migration marker. In that case, start at the earliest recorded login.
        LocalDate trackingFrom = db.queryForObject("""
                SELECT COALESCE(
                    (SELECT DATE(first_login_at) FROM t_dashboard_login_day WHERE user_id=0 AND login_day='1970-01-01'),
                    (SELECT MIN(login_day) FROM t_dashboard_login_day WHERE user_id<>0),
                    ?
                )
                """, LocalDate.class, today);

        var counts = new java.util.HashMap<LocalDate, Long>();
        db.query("""
                SELECT d.login_day, COUNT(*) AS visitors FROM t_dashboard_login_day d
                JOIN t_user u ON u.id = d.user_id AND u.deleted = 0
                WHERE d.login_day BETWEEN ? AND ? AND
                """ + audience + (manager ? " AND d.tenant_id = ?" : "") + " GROUP BY d.login_day",
                rs -> { counts.put(rs.getObject("login_day", LocalDate.class), rs.getLong("visitors")); },
                arguments(first, today, scope, manager ? new Object[]{tenant} : new Object[0]));

        long users = db.queryForObject("SELECT COUNT(*) FROM t_user u WHERE u.deleted=0 AND " + audience, Long.class, scope);
        long institutions = platform ? db.queryForObject("SELECT COUNT(*) FROM t_tenant WHERE deleted=0", Long.class)
                : db.queryForObject("SELECT COUNT(*) FROM t_tenant WHERE deleted=0 AND id=?", Long.class, tenant);
        long courses;
        if (platform || manager) {
            courses = platform ? db.queryForObject("SELECT COUNT(*) FROM t_course WHERE deleted=0", Long.class)
                    : db.queryForObject("SELECT COUNT(*) FROM t_course WHERE deleted=0 AND org_id=?", Long.class, tenant);
        } else if ("TEACHER".equals(TenantContext.getTenantName())) {
            courses = db.queryForObject("SELECT COUNT(*) FROM t_course WHERE deleted=0 AND org_id <=> ? AND (teacher_id=? OR assistant_teacher_id=?)",
                    Long.class, tenant, user, user);
        } else {
            courses = db.queryForObject("""
                    SELECT COUNT(DISTINCT c.id) FROM t_course c JOIN t_course_student e ON e.course_id=c.id
                    WHERE c.deleted=0 AND c.org_id <=> ? AND e.student_code=? AND e.learning_status=1
                    """, Long.class, tenant, user.toString());
        }

        var activity = new java.util.ArrayList<>(db.query("""
                SELECT u.user_name AS name, u.last_login_time AS happened
                FROM t_user u WHERE u.deleted=0 AND u.last_login_time IS NOT NULL AND
                """ + audience + " ORDER BY happened DESC, u.id DESC LIMIT 10", (rs, n) -> event(rs, "login"), scope));
        if (platform || manager) {
            activity.addAll(db.query("SELECT course_name AS name, create_time AS happened FROM t_course WHERE deleted=0"
                            + (manager ? " AND org_id=?" : "") + " AND create_time IS NOT NULL ORDER BY happened DESC,id DESC LIMIT 10",
                    (rs, n) -> event(rs, "course"), scope));
            activity.addAll(db.query("SELECT tenant_name AS name, create_time AS happened FROM t_tenant WHERE deleted=0"
                            + (manager ? " AND id=?" : "") + " AND create_time IS NOT NULL ORDER BY happened DESC,id DESC LIMIT 10",
                    (rs, n) -> event(rs, "institution"), scope));
        }
        if (platform) {
            activity.addAll(db.query("""
                    SELECT role_name AS name, update_time AS happened FROM t_role
                    WHERE deleted=0 AND update_time > create_time ORDER BY happened DESC,id DESC LIMIT 10
                    """, (rs, n) -> event(rs, "role")));
        }
        return new Overview(today, users, institutions, counts.getOrDefault(today, 0L), courses,
                first.datesUntil(today.plusDays(1)).map(day -> new Point(day, counts.getOrDefault(day, day.isBefore(trackingFrom) ? null : 0L))).toList(),
                activity.stream().sorted(java.util.Comparator.comparing(Activity::time).reversed()).limit(10).toList(),
                ocrUsage(first, today, platform, manager, tenant, user),
                zxxkUsage(first, today, platform, manager, tenant, user));
    }

    private List<OcrUsage> ocrUsage(LocalDate first, LocalDate today, boolean platform,
                                    boolean manager, Long tenant, Long user) {
        String scope = platform ? "" : manager ? " AND p.tenant_id=?"
                : " AND p.user_id=? AND p.tenant_id <=> ?";
        Object[] args = platform ? new Object[]{today.atStartOfDay(), first.atStartOfDay(), today.plusDays(1).atStartOfDay()}
                : manager ? new Object[]{today.atStartOfDay(), first.atStartOfDay(), today.plusDays(1).atStartOfDay(), tenant}
                : new Object[]{today.atStartOfDay(), first.atStartOfDay(), today.plusDays(1).atStartOfDay(), user, tenant};
        return db.query("""
                SELECT CASE
                         WHEN t.model LIKE 'ocr:baidu:%' THEN '百度 OCR'
                         WHEN t.model LIKE 'ocr:%' THEN '阿里云 OCR'
                         WHEN LOWER(t.model) LIKE 'qwen%' THEN '千问视觉'
                         ELSE '其他视觉模型'
                       END AS provider,
                       SUM(CASE WHEN t.create_time >= ? THEN 1 ELSE 0 END) AS today_calls,
                       COUNT(*) AS period_calls,
                       SUM(CASE WHEN t.stage = 'ocr_api_rejected' THEN 1 ELSE 0 END) AS rejected,
                       SUM(CASE WHEN t.stage = 'ocr_api_unknown' THEN 1 ELSE 0 END) AS unknown_calls
                FROM t_token_usage t JOIN t_practice p ON p.id=t.practice_id
                WHERE t.create_time >= ? AND t.create_time < ?
                  AND (t.stage IN ('ocr_api','ocr_api_rejected','ocr_api_unknown','answer_match')
                       OR LEFT(t.stage,7)='vision_')
                """ + scope + " GROUP BY provider ORDER BY period_calls DESC, provider",
                (rs, row) -> new OcrUsage(rs.getString("provider"), rs.getLong("today_calls"),
                        rs.getLong("period_calls"), rs.getLong("rejected"), rs.getLong("unknown_calls")), args);
    }

    private List<ZxxkUsage> zxxkUsage(LocalDate first, LocalDate today, boolean platform,
                                      boolean manager, Long tenant, Long user) {
        String scope = platform ? "" : manager ? " AND p.tenant_id=?" : " AND p.user_id=? AND p.tenant_id <=> ?";
        var args = new java.util.ArrayList<Object>(List.of(today.atStartOfDay(), first.atStartOfDay(),
                today.plusDays(1).atStartOfDay()));
        if (!platform) {
            if (!manager) args.add(user);
            args.add(tenant);
        }
        return db.query("""
                SELECT action, SUM(CASE WHEN created_at >= ? THEN 1 ELSE 0 END) AS today_count,
                       COUNT(*) AS period_count
                FROM (
                    SELECT s.created_at, CASE
                        WHEN e.event_source='zxxk_fallback' AND e.outcome='member_download_not_connected'
                            THEN '会员下载未接入'
                        WHEN e.event_source='zxxk_fallback' AND e.outcome NOT IN
                            ('skipped_public_or_local_complete','no_verified_priced_version','missing_exam_name')
                            THEN '学科网查询'
                        WHEN e.event_source LIKE 'https://www.zxxk.com/soft/%.html' AND e.outcome='zxxk_version_selected'
                            THEN '选定候选版本'
                        WHEN e.event_source LIKE 'https://www.zxxk.com/soft/%.html' AND e.outcome='electronic_original'
                            THEN '公开原卷下载并读取'
                        WHEN e.event_source LIKE 'https://www.zxxk.com/soft/%.html' AND e.outcome='zxxk_archive_read'
                            THEN '已授权附件本地读取'
                        WHEN e.event_source LIKE 'https://www.zxxk.com/soft/%.html' AND e.outcome='zxxk_attachment_read_failed'
                            THEN '公开附件下载或读取失败'
                        END AS action
                    FROM t_practice_grading_source s JOIN t_practice p ON p.id=s.practice_id
                    JOIN JSON_TABLE(s.details, '$.reference_completion[*]' COLUMNS (
                        event_source VARCHAR(2048) PATH '$.source', outcome VARCHAR(64) PATH '$.result'
                    )) e ON TRUE
                    WHERE s.source_kind='full_ocr' AND s.created_at >= ? AND s.created_at < ?
                """ + scope + """
                ) events WHERE action IS NOT NULL
                GROUP BY action ORDER BY action
                """, (rs, row) -> new ZxxkUsage(rs.getString("action"), rs.getLong("today_count"),
                        rs.getLong("period_count")), args.toArray());
    }

    private static Object[] arguments(LocalDate first, LocalDate today, Object[] scope, Object[] extra) {
        var params = new java.util.ArrayList<Object>(List.of(first, today));
        java.util.Collections.addAll(params, scope);
        java.util.Collections.addAll(params, extra);
        return params.toArray();
    }

    private static Activity event(java.sql.ResultSet rs, String kind) throws java.sql.SQLException {
        return new Activity(kind, rs.getString("name"), rs.getObject("happened", LocalDateTime.class));
    }
}
