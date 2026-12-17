package com.ai.learning.modules.billing;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 站内通知接口（{@code /api/notices}）。
 * <p>
 * 可见性规则：通知按 scope_id（0 为平台级、其余为机构级）与 audience（ALL / TEACHER / STUDENT / ADMIN）
 * 过滤，机构管理员在数据层被当作 ADMIN；若通知被指定发给某张班级试卷的特定学生，
 * 其它学生会被排除。{@code read} 为幂等操作，重复标记不会报错。
 * 发布只允许管理员调用，scope 由当前管理员的收费管理范围决定。
 */
@RestController
@RequestMapping("/api/notices")
@RequiredArgsConstructor
public class NoticeController extends BaseController {
    private final JdbcTemplate db;
    private final BillingService access;

    public record Notice(String id, String title, String body, String linkUrl, LocalDateTime createdAt, boolean read) {}
    public record Publish(String title, String body, String audience) {}

    /** 列出当前用户可见的通知（最近 100 条），并带出本人是否已读。 */
    @GetMapping
    public Result<List<Notice>> list() {
        return success(db.query("""
                SELECT n.id, n.title, n.body, n.link_url, n.created_at, r.user_id IS NOT NULL AS is_read
                FROM t_system_notice n LEFT JOIN t_system_notice_read r ON r.notice_id = n.id AND r.user_id = ?
                WHERE n.scope_id IN (0, ?) AND n.audience IN ('ALL', ?)
                  AND (NOT EXISTS (SELECT 1 FROM t_class_paper_notice_target t WHERE t.notice_id=n.id)
                       OR EXISTS (SELECT 1 FROM t_class_paper_notice_target t WHERE t.notice_id=n.id AND t.student_id=?))
                  AND (NOT EXISTS (SELECT 1 FROM t_system_notice_staff_target t WHERE t.notice_id=n.id)
                       OR EXISTS (SELECT 1 FROM t_system_notice_staff_target t WHERE t.notice_id=n.id AND t.user_id=?))
                ORDER BY n.id DESC LIMIT 100
                """, (rs, n) -> new Notice(rs.getString("id"), rs.getString("title"), rs.getString("body"),
                rs.getString("link_url"), rs.getObject("created_at", LocalDateTime.class), rs.getBoolean("is_read")),
                access.currentUser(), tenant(), audience(), access.currentUser(), access.currentUser()));
    }

    /** 标记通知已读；通知不可见或不存在时不产生记录，重复调用无副作用。 */
    @PutMapping("/{id}/read")
    public Result<Void> read(@PathVariable Long id) {
        db.update("""
                INSERT INTO t_system_notice_read (notice_id, user_id)
                SELECT n.id, ? FROM t_system_notice n WHERE n.id = ? AND n.scope_id IN (0, ?) AND n.audience IN ('ALL', ?)
                  AND (NOT EXISTS (SELECT 1 FROM t_class_paper_notice_target t WHERE t.notice_id=n.id)
                       OR EXISTS (SELECT 1 FROM t_class_paper_notice_target t WHERE t.notice_id=n.id AND t.student_id=?))
                  AND (NOT EXISTS (SELECT 1 FROM t_system_notice_staff_target t WHERE t.notice_id=n.id)
                       OR EXISTS (SELECT 1 FROM t_system_notice_staff_target t WHERE t.notice_id=n.id AND t.user_id=?))
                ON DUPLICATE KEY UPDATE read_at = read_at
                """, access.currentUser(), id, tenant(), audience(), access.currentUser(), access.currentUser());
        return success();
    }

    /** 管理员发布通知，标题最多 100 字、正文最多 10000 字，接收群体限定为四种取值。 */
    @PostMapping
    public Result<Void> publish(@RequestBody Publish message) {
        long scope = access.managementScope();
        if (message.title() == null || message.title().isBlank() || message.title().trim().length() > 100
                || message.body() == null || message.body().isBlank() || message.body().length() > 10000
                || message.audience() == null || !List.of("ALL", "TEACHER", "STUDENT", "ADMIN").contains(message.audience())) {
            throw new BusinessException("请填写有效的通知标题、内容和接收群体");
        }
        db.update("INSERT INTO t_system_notice (scope_id, audience, title, body) VALUES (?, ?, ?, ?)",
                scope, message.audience(), message.title().trim(), message.body().trim());
        return success();
    }

    private long tenant() {
        return TenantContext.getTenantId() == null ? 0 : TenantContext.getTenantId();
    }

    private String audience() {
        String role = String.valueOf(TenantContext.getTenantName());
        return List.of("TENANT_ADMIN", "INSTITUTION_ADMIN").contains(role) ? "ADMIN" : role;
    }
}
