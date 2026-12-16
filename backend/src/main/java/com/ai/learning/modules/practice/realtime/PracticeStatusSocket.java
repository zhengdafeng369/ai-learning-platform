package com.ai.learning.modules.practice.realtime;

import com.ai.learning.framework.util.JwtUtil;
import com.ai.learning.modules.practice.service.PracticeAccess;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.ai.learning.modules.auth.service.AuthSessions;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 练习批改进度推送端点：前端连上 /api/practice/events/stream 后先发一帧 {token, studentId}，
 * 服务端每 5 秒比对该账号可见练习的快照（id/status/update_time/finish_time/rerun_question_id），
 * 有变化就推 {"type":"changed"}，首次推 {"type":"ready"}，前端收到后自行拉取 /records 或 /result 刷新。
 *
 * <p>鉴权与生命周期约束：握手阶段不校验身份，首帧 token 必须通过 JWT、会话有效性、套餐可看历史、
 * 接口权限与 canReadStudent 五项校验，任一失败或 5 秒内未发首帧即关闭连接；已连上的连接每 15 秒复检一次，
 * 权限/会话失效会立即断开。同一连接只接受一帧 token（重复发送按违规关闭），因此 token 过期需要重连而不是续发。</p>
 *
 * <p>并发说明：连接表是 ConcurrentHashMap，每个连接的读写都在其对象锁内完成；
 * 快照按 (账号, 学生, 是否过滤) 去重，同范围的多个连接只查一次库。快照只取最近 100 条，
 * 超出范围的老练习变化不会触发推送，前端仍需兜底轮询。此处只广播「有变化」，不携带业务数据。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PracticeStatusSocket extends TextWebSocketHandler {
    private final JwtUtil jwt;
    private final com.ai.learning.modules.billing.BillingService billing;
    private final AuthSessions sessions;
    private final com.ai.learning.modules.permissions.FeaturePermissions permissions;
    private final JdbcTemplate db;
    private final PracticeAccess access;
    private final ObjectMapper json;
    private final ConcurrentHashMap<String, Connection> connections = new ConcurrentHashMap<>();

    private static final long RECHECK_AUTH_MS = 15_000;
    private record Scope(PracticeAccess.Account account, Long student, boolean filtered) {}

    private static final class Connection {
        final WebSocketSession session;
        final long started = System.currentTimeMillis();
        String token;
        PracticeAccess.Account account;
        Long student;
        boolean filtered;
        long lastAuthorization;
        List<String> last;

        Connection(WebSocketSession session) {
            this.session = session;
        }
    }

    /**
     * 建立连接时登记会话并限制单帧大小（4KB，防止大 payload 打满内存），此时尚未鉴权。
     */
    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(4096);
        connections.put(session.getId(), new Connection(session));
    }

    /**
     * 处理首帧鉴权消息：解析 token 与可选 studentId，完成五项校验后绑定连接身份。
     *
     * <p>失败语义：token 非法、重复发送、越权读学生、权限或套餐不满足 → 以 POLICY_VIOLATION 关闭；
     * 数据库异常 → SERVER_ERROR 关闭。studentId 为空表示按登录人自身范围推送，
     * 非空则只看该学生（requires canReadStudent）。</p>
     */
    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        Connection connection = connections.get(session.getId());
        if (connection == null) return;
        synchronized (connection) {
            if (connection.token != null) {
                session.close(CloseStatus.POLICY_VIOLATION);
                return;
            }
            try {
                var request = json.readTree(message.getPayload());
                String token = request.path("token").asText();
                if (!jwt.validateToken(token)) {
                    session.close(CloseStatus.POLICY_VIOLATION);
                    return;
                }
                Long user = jwt.getUserId(token);
                var account = new PracticeAccess.Account(user, jwt.getTenantId(token), jwt.getRole(token));
                Long target = request.path("studentId").asText("").isBlank() ? user
                        : Long.valueOf(request.path("studentId").asText());
                if (user == null || !sessions.valid(token, user)
                        || !billing.access(user, account.tenant(), account.role()).canViewHistory()
                        || !permissions.allows(account.role(), "/api/practice/events/stream", "GET")
                        || !access.canReadStudent(account, target)) {
                    session.close(CloseStatus.POLICY_VIOLATION);
                    return;
                }
                connection.token = token;
                connection.account = account;
                connection.student = target;
                connection.lastAuthorization = System.currentTimeMillis();
                connection.filtered = !request.path("studentId").asText("").isBlank();
            } catch (org.springframework.dao.DataAccessException e) {
                session.close(CloseStatus.SERVER_ERROR);
            } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException e) {
                session.close(CloseStatus.POLICY_VIOLATION);
            }
        }
    }

    /**
     * 每 5 秒扫描全部连接：清理未鉴权的僵尸连接、复检 token 与权限、比对快照并推送变化通知。
     *
     * <p>定时任务在单线程调度器上串行执行（fixedDelay），因此快照查询次数直接决定推送延迟；
     * 连接内的异常只关闭该连接，不影响其它客户端。</p>
     */
    @Scheduled(fixedDelay = 5000)
    public void publishChanges() {
        var snapshots = new HashMap<Scope, List<String>>();
        long now = System.currentTimeMillis();
        for (Connection connection : connections.values()) {
            synchronized (connection) {
                try {
                    if (connection.token == null) {
                        if (System.currentTimeMillis() - connection.started > 5000)
                            connection.session.close(CloseStatus.POLICY_VIOLATION);
                        continue;
                    }
                    var account = connection.account;
                    if (!jwt.validateToken(connection.token)) {
                        connection.session.close(CloseStatus.POLICY_VIOLATION);
                        continue;
                    }
                    if (now - connection.lastAuthorization >= RECHECK_AUTH_MS) {
                        if (!sessions.valid(connection.token, account.user())
                                || !billing.access(account.user(), account.tenant(), account.role()).canViewHistory()
                                || !permissions.allows(account.role(), "/api/practice/events/stream", "GET")
                                || !access.canReadStudent(account, connection.student)) {
                            connection.session.close(CloseStatus.POLICY_VIOLATION);
                            continue;
                        }
                        connection.lastAuthorization = now;
                    }
                    var scope = new Scope(account, connection.student, connection.filtered);
                    var current = snapshots.computeIfAbsent(scope, this::readSnapshot);
                    if (!current.equals(connection.last)) {
                        connection.session.sendMessage(new TextMessage(
                                connection.last == null ? "{\"type\":\"ready\"}" : "{\"type\":\"changed\"}"));
                        connection.last = current;
                    }
                } catch (Exception e) {
                    log.debug("批改状态 Socket 已断开", e);
                    try {
                        connection.session.close(CloseStatus.SERVER_ERROR);
                    } catch (IOException ignored) {}
                }
            }
        }
    }

    private List<String> readSnapshot(Scope scope) {
        var account = scope.account();
        boolean allInstitutions = account.platform() && !scope.filtered();
        boolean allStudents = !scope.filtered() && (account.platform() || account.institutionAdmin());
        Long tenant = scope.filtered() ? access.studentTenant(account, scope.student()) : account.tenant();
        var params = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                .addValue("allInstitutions", allInstitutions).addValue("allStudents", allStudents)
                .addValue("tenant", tenant).addValue("student", scope.student())
                .addValue("codes", access.recordStudentCodes(account, scope.filtered() ? scope.student() : null));
        return new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db).query("""
                SELECT id, status, update_time, finish_time, rerun_question_id
                FROM t_practice p WHERE (:allInstitutions OR p.tenant_id <=> :tenant)
                  AND COALESCE(p.deleted,0) = 0
                  AND (:allStudents OR p.student_code IN (:codes) OR (p.user_id = :student AND EXISTS (
                        SELECT 1 FROM t_user u WHERE u.id = p.user_id AND u.user_no = p.student_code AND u.deleted = 0)))
                ORDER BY update_time DESC, id DESC LIMIT 100
                """, params, (rs, i) -> rs.getString(1) + ":" + rs.getString(2) + ":" + rs.getString(3)
                        + ":" + rs.getString(4) + ":" + rs.getString(5));
    }

    /**
     * 断开后移除连接，避免快照扫描继续访问已关闭会话。
     */
    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        connections.remove(session.getId());
    }
}
