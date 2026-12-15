package com.ai.learning.modules.billing;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

/** Publishes a pricing policy and its catalog together, leaving issued orders and grants intact. */
@Service
@RequiredArgsConstructor
@Slf4j
public class BillingDefaults {
    private final BillingService billing;
    private final RechargeCatalog catalog;
    private final JdbcTemplate db;

    public record GeneralTerms(int discountPercent, int rebatePercent) {}
    public record Defaults(GeneralTerms general, List<BigDecimal> deepPrices) {}
    public record Publication(BillingService.Policy policy, RechargeService.Publication plans, GeneralTerms general) {}

    public Defaults read() {
        requirePlatform();
        return new Defaults(
                db.query("SELECT discount_percent, rebate_percent FROM t_billing_defaults WHERE id=1 AND general_published=1",
                        (rs, row) -> new GeneralTerms(rs.getInt(1), rs.getInt(2))).stream().findFirst().orElse(null),
                db.query("SELECT deep_50_price, deep_200_price, deep_500_price FROM t_billing_defaults WHERE id=1",
                        (rs, row) -> List.of(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3)))
                        .stream().findFirst().orElse(List.of(BigDecimal.valueOf(65), BigDecimal.valueOf(60), BigDecimal.valueOf(55))));
    }

    @Transactional
    public void publish(String audience, Publication value) {
        requirePlatform();
        long scope = billing.scopeFor(audience);
        if (value == null || value.policy() == null || value.plans() == null)
            throw new BusinessException("请填写收费规则和套餐");
        var general = value.general();
        if (general != null) {
            if (scope != 0 || !"INSTITUTION".equals(audience))
                throw new BusinessException("首单合作条件仅适用于一般合作机构");
            if (general.discountPercent() < 0 || general.discountPercent() > 99
                    || general.rebatePercent() < 0 || general.rebatePercent() > 100)
                throw new BusinessException("请检查首单优惠和机构返点比例");
            db.update("""
                    INSERT INTO t_billing_defaults (id, general_published, discount_percent, rebate_percent)
                    VALUES (1, 1, ?, ?) ON DUPLICATE KEY UPDATE general_published=1,
                    discount_percent=VALUES(discount_percent), rebate_percent=VALUES(rebate_percent)
                    """, general.discountPercent(), general.rebatePercent());
        }
        billing.savePolicy(audience, value.policy());
        var months = value.plans().months();
        // An audience with no published catalog can still save its initial policy.
        if (months == null || !months.isEmpty() || !catalog.managedPlans(audience).months().isEmpty()) {
            catalog.publishPlans(audience, value.plans());
        }
        log.info("收费方案已发布，scope={}，audience={}，generalDefaults={}", scope, audience, general != null);
    }

    /** These prices are stored for review only. Purchasing continues to use each institution's existing terms. */
    public void saveDeepPrices(List<BigDecimal> prices) {
        requirePlatform();
        if (prices == null || prices.size() != 3 || prices.stream().anyMatch(price -> price == null
                || price.signum() <= 0 || price.stripTrailingZeros().scale() > 2
                || price.compareTo(new BigDecimal("8333333.33")) > 0)
                || prices.get(0).compareTo(prices.get(1)) < 0 || prices.get(1).compareTo(prices.get(2)) < 0)
            throw new BusinessException("请填写三个有效的预购月价，采购量越大单价不得上涨");
        db.update("""
                INSERT INTO t_billing_defaults (id, deep_50_price, deep_200_price, deep_500_price)
                VALUES (1, ?, ?, ?) ON DUPLICATE KEY UPDATE deep_50_price=VALUES(deep_50_price),
                deep_200_price=VALUES(deep_200_price), deep_500_price=VALUES(deep_500_price)
                """, prices.get(0), prices.get(1), prices.get(2));
        log.info("深度合作待启用价格草稿已保存");
    }

    private void requirePlatform() {
        if (!TenantContext.isPlatformAdmin()) throw new BusinessException("仅超级管理员可管理平台收费默认设置");
    }
}
