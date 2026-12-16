package com.ai.learning.modules.billing;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import static com.ai.learning.modules.billing.RechargeService.MONTHS;
import com.ai.learning.modules.billing.RechargeService.Contact;
import com.ai.learning.modules.billing.RechargeService.Plan;
import com.ai.learning.modules.billing.RechargeService.Publication;

/**
 * 管理各机构可发布的充值套餐与联系方式。用机构范围覆盖平台默认设置，
 * 旧数据按原价读取，写入时只记录范围及套餐期限，避免日志暴露联系方式。
 */
@Component
@RequiredArgsConstructor
@Slf4j
class RechargeCatalog {
    private final JdbcTemplate db;
    private final BillingService billing;
    private static final ObjectMapper JSON = new ObjectMapper();
    private record Rules(Map<Integer, Integer> discounts, Map<Integer, PackageBenefits> benefits) {}

    /**
     * 序列化套餐权益为入库 JSON。
     *
     * @param value 待序列化对象，null 时返回 null
     * @return JSON 字符串
     */
    static String encode(Object value) {
        if (value == null) return null;
        try { return JSON.writeValueAsString(value); }
        catch (com.fasterxml.jackson.core.JsonProcessingException error) { throw new IllegalStateException("套餐权益无法保存", error); }
    }

    /**
     * 解析入库的套餐权益 JSON，解析失败视为数据损坏直接抛错，不要静默降级为空配额。
     *
     * @param raw JSON 字符串
     * @return 套餐权益
     */
    static PackageBenefits decodeBenefits(String raw) {
        try { return JSON.readValue(raw, PackageBenefits.class); }
        catch (com.fasterxml.jackson.core.JsonProcessingException error) { throw new IllegalStateException("套餐权益无法读取", error); }
    }

    /**
     * 读取当前管理员可维护的套餐配置（期限、折扣比例与权益）。
     *
     * @param audience 收费对象类型
     * @return 已发布的套餐配置
     */
    Publication managedPlans(String audience) {
        var rules = rules(db, billing.scopeFor(audience), audience);
        return new Publication(List.copyOf(rules.discounts().keySet()), rules.discounts(), rules.benefits());
    }

    /**
     * 发布套餐期限与权益。
     * <p>
     * 期限必须是允许的月数集合，实付比例 1–100（100 为原价）；权益只有平台管理员可以配置，
     * 且必须挂在已发布的期限上。权益字段为空时不覆盖原有值（COALESCE），避免误清空历史配额。
     *
     * @param audience    收费对象类型
     * @param publication 期限、折扣与权益
     */
    void publishPlans(String audience, Publication publication) {
        long scope = billing.scopeFor(audience);
        List<Integer> months = publication.months();
        if (months == null || months.isEmpty() || months.stream().anyMatch(month -> month == null || !MONTHS.contains(month))) {
            throw new BusinessException("请至少选择一种有效的充值套餐");
        }
        Map<Integer, Integer> discounts = publication.discounts() == null ? Map.of() : publication.discounts();
        if (discounts.entrySet().stream().anyMatch(entry -> !months.contains(entry.getKey())
                || entry.getValue() == null || entry.getValue() < 1 || entry.getValue() > 100)) {
            throw new BusinessException("套餐实付比例须为 1 至 100%（100% 为原价）");
        }
        var benefits = publication.benefits();
        if (benefits != null) {
            if (!com.ai.learning.framework.common.TenantContext.isPlatformAdmin())
                throw new BusinessException("仅超级管理员可配置套餐权益");
            for (var entry : benefits.entrySet()) {
                if (!months.contains(entry.getKey()) || entry.getValue() == null)
                    throw new BusinessException("请选择已发布的期限配置权益");
                entry.getValue().validate(audience);
            }
        }
        String durations = MONTHS.stream().filter(months::contains)
                .map(month -> month + ":" + discounts.getOrDefault(month, 100))
                .collect(java.util.stream.Collectors.joining(","));
        db.update("""
                INSERT INTO t_recharge_publication (scope_id,audience,durations,benefits_json) VALUES (?,?,?,?)
                ON DUPLICATE KEY UPDATE durations=VALUES(durations),
                    benefits_json=COALESCE(VALUES(benefits_json),benefits_json)
                """, scope, audience, durations, encode(benefits));
        log.info("套餐已发布，scope={}, audience={}, durations={}", scope, audience, durations);
    }

    /**
     * 按已发布配置计算可选套餐列表。
     * <p>
     * 金额 = 月价 × 月数 × 实付比例，保留两位小数；月价大于 0 时结果不低于 0.01，避免出现 0 元订单。
     *
     * @param db          数据源
     * @param scope       机构 ID，0 表示平台默认
     * @param audience    收费对象类型
     * @param monthlyRate 当前实付月价
     * @return 套餐列表，按允许的月数升序
     */
    static List<Plan> plans(JdbcTemplate db, long scope, String audience, BigDecimal monthlyRate) {
        var rules = rules(db, scope, audience);
        return rules.discounts().entrySet().stream().map(entry -> {
            int months = entry.getKey();
            int discount = entry.getValue();
            BigDecimal amount = monthlyRate.multiply(BigDecimal.valueOf((long) months * discount))
                    .movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
            if (monthlyRate.signum() > 0) amount = amount.max(new BigDecimal("0.01"));
            var benefits = rules.benefits().get(months);
            return new Plan(months, amount, discount, benefits, benefits == null ? null : benefits.version());
        }).toList();
    }

    private static Rules rules(JdbcTemplate db, long scope, String audience) {
        record Stored(String durations, String benefits) {}
        var stored = db.query("""
                SELECT p.durations, COALESCE(p.benefits_json,(SELECT benefits_json FROM t_recharge_publication
                    WHERE scope_id=0 AND audience=p.audience)) benefits_json
                FROM t_recharge_publication p WHERE p.audience=? AND p.scope_id IN (0,?)
                ORDER BY scope_id DESC LIMIT 1
                """, (rs, n) -> new Stored(rs.getString(1), rs.getString(2)), audience, scope).stream().findFirst()
                .orElse(new Stored("INSTITUTION".equals(audience) ? "" : "1", null));
        String value = stored.durations();
        if (value.isEmpty()) return new Rules(Map.of(), Map.of());
        Map<Integer, Integer> discounts = new LinkedHashMap<>();
        for (String item : value.split(",")) {
            String[] parts = item.split(":");
            discounts.put(Integer.valueOf(parts[0]), parts.length == 2 ? Integer.valueOf(parts[1]) : 100);
        }
        Map<Integer, Integer> ordered = new LinkedHashMap<>();
        MONTHS.stream().filter(discounts::containsKey).forEach(month -> ordered.put(month, discounts.get(month)));
        try {
            Map<Integer, PackageBenefits> benefits = stored.benefits() == null ? Map.of()
                    : JSON.readValue(stored.benefits(), new TypeReference<>() {});
            return new Rules(ordered, benefits);
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IllegalStateException("已发布套餐权益无法读取", error);
        }
    }

    /**
     * 读取当前管理员所属范围的收费联系方式。
     *
     * @return 联系信息；未配置时返回 null
     */
    Contact managedContact() {
        return contact(billing.managementScope());
    }

    /**
     * 按范围读取收费联系方式，供前台在缴费页面展示。
     *
     * @param scope 机构 ID，0 表示平台
     * @return 联系信息；未配置时返回 null
     */
    Contact contact(long scope) {
        return db.query("SELECT name,phone,email FROM t_billing_contact WHERE scope_id=?",
                (rs, n) -> new Contact(rs.getString(1), rs.getString(2), rs.getString(3)), scope)
                .stream().findFirst().orElse(null);
    }

    /**
     * 保存当前管理员范围的收费联系方式。
     * <p>
     * 三项都为空视为清除配置；电话与邮箱至少要留一项，并做格式与长度校验，
     * 目的是让家长/机构总能找到缴费入口，同时避免写入控制字符。
     *
     * @param value 联系信息
     */
    void saveContact(Contact value) {
        long scope = billing.managementScope();
        String name = clean(value.name());
        String phone = clean(value.phone());
        String email = clean(value.email());
        if (name.isEmpty() && phone.isEmpty() && email.isEmpty()) {
            db.update("DELETE FROM t_billing_contact WHERE scope_id=?", scope);
            log.info("收费联系信息已移除，scope={}", scope);
            return;
        }
        if (name.length() > 80 || name.codePoints().anyMatch(Character::isISOControl)
                || (!phone.isEmpty() && !phone.matches("[+0-9][0-9 ()-]{4,31}"))
                || (!email.isEmpty() && (email.length() > 120 || !email.matches("[A-Za-z0-9._+%-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")))
                || (phone.isEmpty() && email.isEmpty())) {
            throw new BusinessException("请至少填写有效的收费联系电话或邮箱");
        }
        db.update("""
                INSERT INTO t_billing_contact (scope_id,name,phone,email) VALUES (?,?,?,?)
                ON DUPLICATE KEY UPDATE name=VALUES(name),phone=VALUES(phone),email=VALUES(email)
                """, scope, name, phone, email);
        log.info("收费联系信息已保存，scope={}", scope);
    }

    private String clean(String value) {
        return value == null ? "" : value.strip();
    }

}
