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

@RestController
@RequestMapping("/api/notices")
@RequiredArgsConstructor
public class NoticeController extends BaseController {
    private final JdbcTemplate db;
    private final BillingService access;

    public record Notice(String id, String title, String body, LocalDateTime createdAt, boolean read) {}
    public record Publish(String title, String body, String audience) {}

    @GetMapping
    public Result<List<Notice>> list() {
        return success(db.query("""
                SELECT n.id, n.title, n.body, n.created_at, r.user_id IS NOT NULL AS is_read
                FROM t_system_notice n LEFT JOIN t_system_notice_read r ON r.notice_id = n.id AND r.user_id = ?
                WHERE n.scope_id IN (0, ?) AND n.audience IN ('ALL', ?)
                  AND NOT EXISTS (SELECT 1 FROM t_class_paper_notice_target t WHERE t.notice_id=n.id AND t.student_id<>?)
                ORDER BY n.id DESC LIMIT 100
                """, (rs, n) -> new Notice(rs.getString("id"), rs.getString("title"), rs.getString("body"),
                rs.getObject("created_at", LocalDateTime.class), rs.getBoolean("is_read")),
                access.currentUser(), tenant(), audience(), access.currentUser()));
    }

    @PutMapping("/{id}/read")
    public Result<Void> read(@PathVariable Long id) {
        db.update("""
                INSERT INTO t_system_notice_read (notice_id, user_id)
                SELECT n.id, ? FROM t_system_notice n WHERE n.id = ? AND n.scope_id IN (0, ?) AND n.audience IN ('ALL', ?)
                  AND NOT EXISTS (SELECT 1 FROM t_class_paper_notice_target t WHERE t.notice_id=n.id AND t.student_id<>?)
                ON DUPLICATE KEY UPDATE read_at = read_at
                """, access.currentUser(), id, tenant(), audience(), access.currentUser());
        return success();
    }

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
