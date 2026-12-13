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

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(4096);
        connections.put(session.getId(), new Connection(session));
    }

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

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        connections.remove(session.getId());
    }
}
