package com.ai.learning.modules.dashboard;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 试卷来源网站（学科网、二一教育、菁优网）的注册状态台账。
 * <p>
 * 网站清单与接入方式写死在 {@link #SITES}，数据库只保存人工维护的注册状态；
 * 未维护过的站点返回 unknown，新增站点必须先在此登记，否则保存会被拒绝。
 */
@Service
@RequiredArgsConstructor
public class PaperSourceAccounts {
    private final JdbcTemplate db;

    private record Site(String id, String name, String registrationUrl, String integration) {}
    private record Registration(String status, LocalDateTime updatedAt) {}
    public record Item(String id, String name, String registrationUrl, String integration,
                       String status, LocalDateTime updatedAt) {}

    private static final List<Site> SITES = List.of(
            new Site("zxxk", "学科网", "https://www.zxxk.com/", "公开检索、授权文件归档。会员会话未接入"),
            new Site("21cnjy", "二一教育", "https://www.21cnjy.com/help/help_register.shtml", "公开资料检索和读取"),
            new Site("jyeoo", "菁优网", "https://www.jyeoo.com/account/RegisterFormNew", "目前仅人工参考，账号会话未接入")
    );
    private static final Set<String> STATUSES = Set.of("unknown", "not_registered", "registered");

    /**
     * 列出所有受支持站点及其当前注册状态。
     *
     * @return 站点列表，未维护过的站点状态为 unknown、更新时间为 null
     */
    public List<Item> list() {
        Map<String, Registration> registrations = new java.util.HashMap<>();
        db.query("SELECT site_key, registration_status, updated_at FROM t_paper_source_account", rs -> {
            registrations.put(rs.getString(1), new Registration(rs.getString(2), rs.getTimestamp(3).toLocalDateTime()));
        });
        return SITES.stream().map(site -> {
            var state = registrations.get(site.id());
            return new Item(site.id(), site.name(), site.registrationUrl(), site.integration(),
                    state == null ? "unknown" : state.status(), state == null ? null : state.updatedAt());
        }).toList();
    }

    /**
     * 保存站点注册状态（有则更新无则插入），并记录更新人。
     *
     * @param site    站点标识，必须是已登记的站点
     * @param status  注册状态：unknown / not_registered / registered
     * @param updater 操作人用户 ID
     */
    public void save(String site, String status, long updater) {
        if (status == null || !STATUSES.contains(status) || SITES.stream().noneMatch(item -> item.id().equals(site))) {
            throw new BusinessException("网站或注册状态无效");
        }
        db.update("""
                INSERT INTO t_paper_source_account (site_key, registration_status, updated_by)
                VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE registration_status=?, updated_by=?, updated_at=CURRENT_TIMESTAMP
                """, site, status, updater, status, updater);
    }
}
