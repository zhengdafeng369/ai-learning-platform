package com.ai.learning.modules.practice.service;

import com.ai.learning.framework.util.JwtUtil;
import com.ai.learning.modules.practice.entity.ReportAccessCode;
import com.ai.learning.modules.practice.mapper.ReportAccessCodeMapper;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.service.UserService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 家长报告的凭据解析与访问限流，分享页、PDF 和家长回执共用同一套实现：
 * 访问码只认 6 位数字且必须有效，分享链接只认签名内的学生与周期，不接受客户端传入学生。
 */
@Component
@RequiredArgsConstructor
public class ReportShareAccess {

    /** 凭据校验失败次数达到该值后进入冷却。 */
    private static final int FAILURE_LIMIT = 10;
    /** 冷却时长：10 分钟。 */
    private static final long COOLDOWN_MS = 10L * 60 * 1000;

    private final JwtUtil jwt;
    private final UserService users;
    private final ReportAccessCodeMapper accessCodes;

    /** 每分钟尝试额度，按「来源地址 + 接口桶」分别计数，单实例部署。 */
    private final Map<String, long[]> buckets = new ConcurrentHashMap<>();
    /** 连续校验失败计数与冷却截止时间。 */
    private final Map<String, long[]> failures = new ConcurrentHashMap<>();

    /** 凭据解析结果：学生、机构、周期、可选周次、学科与展示名。 */
    public record Share(Long student, Long tenant, String period, LocalDate week, String subject, String name) {}

    /**
     * 解析分享链接。签名无效、过期或类型不匹配时抛出异常，由调用方统一提示重新生成。
     */
    public Share byToken(String token) {
        Claims claims = jwt.parseToken(token);
        if (!"report-share".equals(String.valueOf(claims.get("type")))) {
            throw new IllegalArgumentException("not a report share token");
        }
        Long student = Long.valueOf(String.valueOf(claims.get("studentId")));
        Long tenant = claims.get("tenantId") == null ? null
                : Long.valueOf(String.valueOf(claims.get("tenantId")));
        String period = claims.get("period") == null ? "week" : String.valueOf(claims.get("period"));
        String weekText = claims.get("week") == null ? null : String.valueOf(claims.get("week"));
        LocalDate week = weekText == null || weekText.isBlank() ? null : LocalDate.parse(weekText);
        String subject = claims.get("subject") == null ? null : String.valueOf(claims.get("subject"));
        return new Share(student, tenant, period, week, subject, name(student));
    }

    /**
     * 按 6 位访问码解析，只认启用状态的码；不存在或已停用时返回 null。
     */
    public Share byCode(String code) {
        ReportAccessCode record = code(code);
        if (record == null) return null;
        return new Share(record.getStudentId(), record.getTenantId(), record.getPeriod(), null,
                record.getSubject(), name(record.getStudentId()));
    }

    /** 访问码查询：格式不符或已停用都返回 null。 */
    public ReportAccessCode code(String code) {
        if (code == null || !code.matches("\\d{6}")) {
            return null;
        }
        return accessCodes.selectOne(new LambdaQueryWrapper<ReportAccessCode>()
                .eq(ReportAccessCode::getCode, code)
                .eq(ReportAccessCode::getStatus, 1)
                .last("LIMIT 1"));
    }

    /**
     * 固定窗口限流：同一来源地址在 1 分钟内最多放行 limit 次，按桶独立计数。
     */
    public boolean allow(String bucket, String ip, int limit) {
        long now = System.currentTimeMillis();
        long[] slot = buckets.computeIfAbsent(bucket + "|" + ip, key -> new long[]{now, 0});
        synchronized (slot) {
            if (now - slot[0] > 60_000L) {
                slot[0] = now;
                slot[1] = 0;
            }
            if (slot[1] >= limit) {
                return false;
            }
            slot[1]++;
        }
        return true;
    }

    /** 该来源地址是否仍在连续校验失败的冷却期内。 */
    public boolean cooling(String ip) {
        long[] slot = failures.get(ip);
        if (slot == null) return false;
        synchronized (slot) {
            return slot[1] > System.currentTimeMillis();
        }
    }

    /** 记录一次凭据校验失败，连续失败达到上限则冷却 10 分钟。 */
    public void failed(String ip) {
        long now = System.currentTimeMillis();
        long[] slot = failures.computeIfAbsent(ip, key -> new long[]{0, 0});
        synchronized (slot) {
            slot[0]++;
            if (slot[0] >= FAILURE_LIMIT) {
                slot[0] = 0;
                slot[1] = now + COOLDOWN_MS;
            }
        }
    }

    /** 校验成功后清零连续失败计数。 */
    public void passed(String ip) {
        long[] slot = failures.get(ip);
        if (slot == null) return;
        synchronized (slot) {
            slot[0] = 0;
        }
    }

    private String name(Long student) {
        User user = users.getById(student);
        return user == null ? "学生" : user.getUserName();
    }

    /** 学科编码转展示名，报告页、PDF 与回执保持一致。 */
    public static String subjectName(String code) {
        if (code == null) return "未分类";
        int index = code.lastIndexOf('_');
        String key = index >= 0 ? code.substring(index + 1) : code;
        String name = switch (key) {
            case "Math" -> "数学";
            case "Chinese" -> "语文";
            case "English" -> "英语";
            case "Chemistry" -> "化学";
            case "Physics" -> "物理";
            case "Biology" -> "生物";
            case "History" -> "历史";
            case "Geography" -> "地理";
            case "Politics" -> "政治";
            default -> null;
        };
        if (name == null) return code;
        String stage = code.startsWith("JHighSchool_") || code.contains("MiddleSchool") ? "初中"
                : code.startsWith("SHighSchool_") ? "高中" : "";
        return stage + name;
    }
}
