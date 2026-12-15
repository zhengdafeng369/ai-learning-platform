package com.ai.learning.modules.practice.service;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 错题集复习服务端状态：状态落库、复习事件流水、周计划、月度统计与期末清单。
 * <p>
 * 错题本体仍由 {@link LearningHistory#mistakes} 派生查询，本服务只补状态：
 * 错题由 {@link MistakeReconcileService} 后台对账登记进 t_mistake_item，学生查看错题集时再补一次
 * 当页懒登记兜底（幂等），没有状态记录的历史错题按待巩固返回，
 * 因此前端不再需要用 localStorage 维护复习进度。
 */
@Service
@RequiredArgsConstructor
public class MistakeReviewService {
    private static final ZoneId ZONE = MistakeReviewRules.ZONE;
    private static final int FINAL_REVIEW_LIMIT = 100;

    private final JdbcTemplate db;
    private final LearningHistory history;
    private final PracticeAccess access;

    public record BoardItem(String mistakeId, LearningHistory.Mistake mistake, String state,
                            LocalDateTime lastReviewAt, int relapseCount) {}

    public record Board(long total, List<BoardItem> records) {}

    public record ReviewRequest(Long mistakeId, String stage, String action, String result, Boolean corrected) {}

    public record ReviewResult(long mistakeId, String state, String nextStage, int relapseCount,
                               LocalDateTime lastReviewAt, LocalDateTime fixedAt, LocalDateTime dormantAt,
                               boolean repeated) {}

    /** 周计划里的一个槽位：某天某个阶段的一次复习，done 表示该错题该日期该阶段已有复习记录。 */
    public record PlanSlot(LocalDate date, String stage, String action, boolean done) {}

    public record PlanItem(long mistakeId, String questionId, String questionNo, String subject,
                           String knowledgePointName, String state, LocalDateTime firstWrongTime,
                           List<PlanSlot> slots) {}

    public record Plan(String studentId, LocalDate weekStart, LocalDate weekEnd, List<PlanItem> records) {}

    public record Stats(String month, int total, int fixed, int relapse, int dormant) {}

    public record FinalItem(long mistakeId, String questionId, String questionNo, String subject,
                            String knowledgePointName, String state, int relapseCount,
                            LocalDateTime firstWrongTime, LocalDateTime lastReviewAt, LocalDateTime fixedAt) {}

    public record FinalReview(String term, int total, List<FinalItem> records) {}

    private record ItemState(long id, String questionId, String state, LocalDateTime lastReviewAt, int relapseCount) {}

    private record KnowledgePoint(Long id, String name) {}

    private record Item(long id, Long studentId, Long tenantId, String questionId, Long knowledgePointId,
                        LocalDateTime firstWrongTime, String state, int relapseCount,
                        LocalDateTime fixedAt, LocalDateTime dormantAt, LocalDateTime lastReviewAt) {}

    private static final String ITEM_COLUMNS = """
            id, student_id, tenant_id, question_id, knowledge_point_id, first_wrong_time, state,
            relapse_count, fixed_at, dormant_at, last_review_at
            """;

    /**
     * 错题集列表：既有派生结果 + 状态三字段。学生维度会把当页错题登记进状态表，
     * 全平台或整机构视图无法定位到单个学生，状态统一按待巩固返回，不写状态表。
     */
    @Transactional(rollbackFor = Exception.class)
    public Board board(Long tenant, Long student, boolean platformOverview, int page, int size, String state) {
        if (!platformOverview && student == null && (tenant == null || tenant <= 0)) {
            return new Board(0, List.of());
        }
        String wanted = state == null || state.isBlank() ? null : state.strip();
        if (wanted != null && !MistakeReviewRules.knownState(wanted)) {
            throw new BusinessException("错题状态无效");
        }
        var derived = history.mistakes(tenant, student, platformOverview, page, size,
                new LearningHistory.MistakeFilters(null, null, null, null, null, null, null, List.of()));
        if (student == null) {
            var records = derived.records().stream()
                    .map(mistake -> new BoardItem(null, mistake, MistakeReviewRules.PENDING, null, 0))
                    .filter(item -> wanted == null || wanted.equals(item.state()))
                    .toList();
            return new Board(derived.total(), records);
        }
        collect(tenant, student, derived.records());
        var states = itemStates(tenant, student, derived.records());
        var records = derived.records().stream().map(mistake -> {
            var item = states.get(mistake.questionId());
            return new BoardItem(item == null ? null : Long.toString(item.id()), mistake,
                    item == null ? MistakeReviewRules.PENDING : item.state(),
                    item == null ? null : item.lastReviewAt(), item == null ? 0 : item.relapseCount());
        }).filter(item -> wanted == null || wanted.equals(item.state())).toList();
        return new Board(derived.total(), records);
    }

    /**
     * 提交一次复习结果：写事件流水、更新最近复习时间，并按双级证据重算状态。
     * 同一错题同一天同一阶段只记一次：重复提交不再写事件、不再推进状态，直接返回当前状态并标记 repeated，
     * 避免连点或刷新重提把复发次数、修正时间改乱。
     */
    @Transactional(rollbackFor = Exception.class)
    public ReviewResult review(PracticeAccess.Account account, ReviewRequest request) {
        if (request == null || request.mistakeId() == null) {
            throw new BusinessException("请选择要提交的错题");
        }
        if (!MistakeReviewRules.knownStage(request.stage())) {
            throw new BusinessException("复习阶段无效");
        }
        if (!MistakeReviewRules.knownAction(request.action())) {
            throw new BusinessException("复习动作无效");
        }
        if (!MistakeReviewRules.knownResult(request.result())) {
            throw new BusinessException("复习结果无效");
        }
        if (request.corrected() == null) {
            throw new BusinessException("请提交本次是否答对");
        }
        if (MistakeReviewRules.WRONG.equals(request.result()) && request.corrected()) {
            throw new BusinessException("复习结果为答错时不能标记为本次答对");
        }
        var item = item(request.mistakeId());
        if (item == null) {
            throw new BusinessException("错题记录不存在");
        }
        if (!account.platform() && !Objects.equals(item.tenantId(), account.tenant())) {
            throw new BusinessException("无权提交该错题的复习结果");
        }
        if (!access.canReadStudent(account, item.studentId())) {
            throw new BusinessException("无权提交该错题的复习结果");
        }
        var now = LocalDateTime.now(ZONE);
        var event = new MistakeReviewRules.Event(request.stage(), request.action(), request.result(),
                Boolean.TRUE.equals(request.corrected()));
        if (duplicated(item.id(), request.stage(), now.toLocalDate())) {
            return new ReviewResult(item.id(), item.state(), MistakeReviewRules.nextStage(item.state(), request.stage()),
                    item.relapseCount(), item.lastReviewAt(), item.fixedAt(), item.dormantAt(), true);
        }
        var transition = MistakeReviewRules.apply(item.state(), event, evidence(item));
        db.update("""
                INSERT INTO t_mistake_review_log (mistake_id, student_id, tenant_id, stage, action, result,
                    corrected, answered_at, created_time)
                VALUES (?,?,?,?,?,?,?,?,?)
                """, item.id(), item.studentId(), item.tenantId(), request.stage(), request.action(),
                request.result(), Boolean.TRUE.equals(request.corrected()), now, now);
        db.update("""
                UPDATE t_mistake_item SET
                    fixed_at = CASE WHEN ? = 'fixed' AND state <> 'fixed' THEN ? ELSE fixed_at END,
                    dormant_at = CASE WHEN ? = 'dormant' AND state <> 'dormant' THEN ? ELSE dormant_at END,
                    relapse_count = relapse_count + ?,
                    state = ?,
                    last_review_at = ?,
                    updated_time = ?
                WHERE id = ?
                """, transition.state(), now, transition.state(), now, transition.relapse() ? 1 : 0,
                transition.state(), now, now, item.id());
        return new ReviewResult(item.id(), transition.state(), transition.nextStage(),
                item.relapseCount() + (transition.relapse() ? 1 : 0), now,
                transition.fixedEntered() ? now : item.fixedAt(),
                transition.dormantEntered() ? now : item.dormantAt(), false);
    }

    /**
     * 周计划：按 ISO 周返回该周的复习安排，已修正与休眠不排周任务。
     * 每个槽位带完成标记，口径是「该错题 + 该日期 + 该阶段」在复习事件流水里是否已有记录，
     * 因此同一天早/中/晚三条槽位各算各的，不会因为提交了其中一条就把另外两条也标成已完成。
     * 若该周包含月末最后一天，额外追加已修正错题的月末回归。
     */
    public Plan plan(Long tenant, Long student, LocalDate week) {
        var range = MistakeReviewRules.weekRange(week);
        if (student == null) {
            return new Plan(null, range.start(), range.endExclusive(), List.of());
        }
        var scheduled = new ArrayList<PlanItem>();
        activeItems(tenant, student).forEach(item -> {
            if (item.firstWrongTime() == null || !MistakeReviewRules.scheduled(item.state())) {
                return;
            }
            var slots = MistakeReviewRules.weeklySlots(item.firstWrongTime().toLocalDate(), range.start());
            if (!slots.isEmpty()) {
                scheduled.add(withSlots(item, slots));
            }
        });
        var monthEnd = MistakeReviewRules.monthEndInWeek(range.start());
        if (monthEnd != null) {
            monthlyItems(tenant, student).forEach(item -> scheduled.add(withSlots(item, List.of(
                    new MistakeReviewRules.Slot(monthEnd, MistakeReviewRules.MONTHLY,
                            MistakeReviewRules.MONTHLY_RECAP)))));
        }
        var done = doneSlots(student, scheduled, range);
        var records = scheduled.stream().map(item -> new PlanItem(item.mistakeId(), item.questionId(),
                item.questionNo(), item.subject(), item.knowledgePointName(), item.state(), item.firstWrongTime(),
                item.slots().stream().map(slot -> new PlanSlot(slot.date(), slot.stage(), slot.action(),
                        done.contains(slotKey(item.mistakeId(), slot.date(), slot.stage())))).toList())).toList();
        return new Plan(student.toString(), range.start(), range.endExclusive(), records);
    }

    /** 把规则算出的槽位包成待判定的计划项，完成标记先给 false，随后由一次批量查询补齐。 */
    private static PlanItem withSlots(PlanItem item, List<MistakeReviewRules.Slot> slots) {
        return new PlanItem(item.mistakeId(), item.questionId(), item.questionNo(), item.subject(),
                item.knowledgePointName(), item.state(), item.firstWrongTime(),
                slots.stream().map(slot -> new PlanSlot(slot.date(), slot.stage(), slot.action(), false)).toList());
    }

    /** 自然月统计：当月新收集、当月转修正、当月复发、当月进入休眠。 */
    public Stats stats(Long tenant, Long student, String month) {
        if (!MistakeReviewRules.validMonth(month)) {
            throw new BusinessException("月份格式应为 YYYY-MM");
        }
        var range = MistakeReviewRules.monthRange(month);
        if (student == null) {
            return new Stats(range.month(), 0, 0, 0, 0);
        }
        var from = range.start().atStartOfDay();
        var to = range.endExclusive().atStartOfDay();
        int total = count("""
                SELECT COUNT(*) FROM t_mistake_item
                WHERE tenant_id <=> ? AND student_id = ? AND first_wrong_time >= ? AND first_wrong_time < ?
                """, tenant, student, from, to);
        int fixed = count("""
                SELECT COUNT(*) FROM t_mistake_item
                WHERE tenant_id <=> ? AND student_id = ? AND fixed_at >= ? AND fixed_at < ?
                """, tenant, student, from, to);
        int relapse = count("""
                SELECT COUNT(*) FROM t_mistake_review_log
                WHERE tenant_id <=> ? AND student_id = ? AND result = 'wrong'
                  AND answered_at >= ? AND answered_at < ?
                """, tenant, student, from, to);
        int dormant = count("""
                SELECT COUNT(*) FROM t_mistake_item
                WHERE tenant_id <=> ? AND student_id = ? AND dormant_at >= ? AND dormant_at < ?
                """, tenant, student, from, to);
        return new Stats(range.month(), total, fixed, relapse, dormant);
    }

    /** 期末重点清单：未修正优先、复发次数降序、首次答错时间升序，最多 100 条。 */
    public FinalReview finalReview(Long tenant, Long student, String term) {
        String normalized = term == null || term.isBlank() ? null : term.strip();
        if (student == null) {
            return new FinalReview(normalized, 0, List.of());
        }
        var records = db.query("""
                SELECT m.id, m.question_id, q.question_no, m.subject, m.knowledge_point_name, m.state,
                       m.relapse_count, m.first_wrong_time, m.last_review_at, m.fixed_at
                FROM t_mistake_item m
                LEFT JOIN t_question q ON q.id = m.question_id
                WHERE m.tenant_id <=> ? AND m.student_id = ?
                  AND %s
                ORDER BY CASE WHEN m.state IN ('fixed','dormant') THEN 1 ELSE 0 END,
                         m.relapse_count DESC, m.first_wrong_time ASC, m.id ASC
                LIMIT %d
                """.formatted(LearningHistory.STILL_MISTAKE, FINAL_REVIEW_LIMIT),
                (rs, row) -> new FinalItem(rs.getLong("id"), rs.getString("question_id"), rs.getString("question_no"),
                        rs.getString("subject"), rs.getString("knowledge_point_name"), rs.getString("state"),
                        rs.getInt("relapse_count"), rs.getObject("first_wrong_time", LocalDateTime.class),
                        rs.getObject("last_review_at", LocalDateTime.class),
                        rs.getObject("fixed_at", LocalDateTime.class)),
                tenant, student);
        return new FinalReview(normalized, records.size(), records);
    }

    /** 把当页错题登记进状态表；已存在的记录只保留更早的首次答错时间，不改状态。 */
    private void collect(Long tenant, Long student, List<LearningHistory.Mistake> mistakes) {
        if (mistakes.isEmpty()) {
            return;
        }
        var earliest = new LinkedHashMap<String, LearningHistory.Mistake>();
        for (var mistake : mistakes) {
            var current = earliest.get(mistake.questionId());
            if (current == null || earlier(mistake.time(), current.time())) {
                earliest.put(mistake.questionId(), mistake);
            }
        }
        var points = knowledgePoints(earliest.keySet());
        var now = LocalDateTime.now(ZONE);
        earliest.forEach((questionId, mistake) -> {
            Long question = parseId(questionId);
            if (question == null) {
                return;
            }
            var point = points.get(questionId);
            String pointName = point != null && point.name() != null ? point.name() : mistake.knowledgePoint();
            var firstWrong = mistake.time() == null ? now : mistake.time();
            db.update("""
                    INSERT INTO t_mistake_item (tenant_id, student_id, question_id, practice_id, subject,
                        knowledge_point_id, knowledge_point_name, first_wrong_time, state, relapse_count,
                        created_time, updated_time)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                    ON DUPLICATE KEY UPDATE first_wrong_time = LEAST(first_wrong_time, ?)
                    """, tenant, student, question, parseId(mistake.practiceId()), mistake.subject(),
                    point == null ? null : point.id(), pointName, firstWrong, MistakeReviewRules.PENDING, 0,
                    now, now, firstWrong);
        });
    }

    private Map<String, KnowledgePoint> knowledgePoints(Iterable<String> questionIds) {
        var ids = new ArrayList<Long>();
        for (String id : questionIds) {
            Long parsed = parseId(id);
            if (parsed != null) {
                ids.add(parsed);
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        var points = new HashMap<String, KnowledgePoint>();
        db.query("""
                SELECT q.id, q.knowledge_point_id, kp.name
                FROM t_question q
                LEFT JOIN t_knowledge_point kp ON kp.id = q.knowledge_point_id
                WHERE q.id IN (%s)
                """.formatted(String.join(",", java.util.Collections.nCopies(ids.size(), "?"))),
                rs -> {
                    points.put(rs.getString("id"), new KnowledgePoint(
                            rs.getObject("knowledge_point_id", Long.class), rs.getString("name")));
                }, ids.toArray());
        return points;
    }

    private Map<String, ItemState> itemStates(Long tenant, Long student, List<LearningHistory.Mistake> mistakes) {
        var ids = new ArrayList<Long>();
        for (var mistake : mistakes) {
            Long parsed = parseId(mistake.questionId());
            if (parsed != null && !ids.contains(parsed)) {
                ids.add(parsed);
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        var params = new ArrayList<Object>();
        params.add(tenant);
        params.add(student);
        params.addAll(ids);
        var states = new HashMap<String, ItemState>();
        db.query("""
                SELECT id, question_id, state, last_review_at, relapse_count
                FROM t_mistake_item
                WHERE tenant_id <=> ? AND student_id = ? AND question_id IN (%s)
                """.formatted(String.join(",", java.util.Collections.nCopies(ids.size(), "?"))),
                rs -> {
                    states.put(rs.getString("question_id"), new ItemState(rs.getLong("id"), rs.getString("question_id"),
                            rs.getString("state"), rs.getObject("last_review_at", LocalDateTime.class),
                            rs.getInt("relapse_count")));
                }, params.toArray());
        return states;
    }

    private List<PlanItem> activeItems(Long tenant, Long student) {
        return db.query("""
                SELECT m.id, m.question_id, q.question_no, m.subject, m.knowledge_point_name, m.state, m.first_wrong_time
                FROM t_mistake_item m
                LEFT JOIN t_question q ON q.id = m.question_id
                WHERE m.tenant_id <=> ? AND m.student_id = ? AND m.state IN ('pending','reviewing')
                  AND %s
                ORDER BY CASE WHEN m.state = 'reviewing' THEN 0 ELSE 1 END, m.first_wrong_time, m.id
                """.formatted(LearningHistory.STILL_MISTAKE), (rs, row) -> new PlanItem(rs.getLong("id"),
                rs.getString("question_id"), rs.getString("question_no"), rs.getString("subject"),
                rs.getString("knowledge_point_name"), rs.getString("state"),
                rs.getObject("first_wrong_time", LocalDateTime.class), List.of()),
                tenant, student);
    }

    private List<PlanItem> monthlyItems(Long tenant, Long student) {
        return db.query("""
                SELECT m.id, m.question_id, q.question_no, m.subject, m.knowledge_point_name, m.state, m.first_wrong_time
                FROM t_mistake_item m
                LEFT JOIN t_question q ON q.id = m.question_id
                WHERE m.tenant_id <=> ? AND m.student_id = ? AND m.state = 'fixed'
                  AND %s
                ORDER BY m.fixed_at, m.id
                """.formatted(LearningHistory.STILL_MISTAKE), (rs, row) -> new PlanItem(rs.getLong("id"),
                rs.getString("question_id"), rs.getString("question_no"), rs.getString("subject"),
                rs.getString("knowledge_point_name"), rs.getString("state"),
                rs.getObject("first_wrong_time", LocalDateTime.class), List.of()),
                tenant, student);
    }

    /**
     * 一次查询取回该周内所有已提交的复习槽位：按「错题 + 日期 + 阶段」拼键。
     * 错题范围已由 activeItems/monthlyItems 按租户与权限筛过，这里只按学生、错题与日期收敛，避免逐槽位查库。
     */
    private Set<String> doneSlots(Long student, List<PlanItem> scheduled, MistakeReviewRules.WeekRange range) {
        if (scheduled.isEmpty()) {
            return Set.of();
        }
        var ids = scheduled.stream().map(PlanItem::mistakeId).distinct().toList();
        var params = new ArrayList<Object>();
        params.add(student);
        params.add(range.start().atStartOfDay());
        params.add(range.endExclusive().atStartOfDay());
        params.addAll(ids);
        var done = new HashSet<String>();
        db.query("""
                SELECT mistake_id, DATE(answered_at) AS answered_day, stage
                FROM t_mistake_review_log
                WHERE student_id = ? AND answered_at >= ? AND answered_at < ?
                  AND mistake_id IN (%s)
                """.formatted(String.join(",", java.util.Collections.nCopies(ids.size(), "?"))),
                rs -> {
                    done.add(slotKey(rs.getLong("mistake_id"),
                            rs.getObject("answered_day", LocalDate.class), rs.getString("stage")));
                },
                params.toArray());
        return done;
    }

    private static String slotKey(long mistakeId, LocalDate date, String stage) {
        return mistakeId + ":" + date + ":" + stage;
    }

    private Item item(long id) {
        var rows = db.query("SELECT " + ITEM_COLUMNS + " FROM t_mistake_item WHERE id = ?",
                (rs, row) -> new Item(rs.getLong("id"), rs.getObject("student_id", Long.class),
                        rs.getObject("tenant_id", Long.class), rs.getString("question_id"),
                        rs.getObject("knowledge_point_id", Long.class),
                        rs.getObject("first_wrong_time", LocalDateTime.class), rs.getString("state"),
                        rs.getInt("relapse_count"), rs.getObject("fixed_at", LocalDateTime.class),
                        rs.getObject("dormant_at", LocalDateTime.class),
                        rs.getObject("last_review_at", LocalDateTime.class)), id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 双级证据：题目级看不同日期的答对次数，知识点级看首次答错后的连续正确。 */
    private MistakeReviewRules.Evidence evidence(Item item) {
        var since = item.firstWrongTime() == null ? LocalDateTime.of(1970, 1, 1, 0, 0) : item.firstWrongTime();
        Integer questionDays = db.queryForObject("""
                SELECT COUNT(DISTINCT DATE(a.update_time)) FROM t_student_answer a
                WHERE a.student_code = ? AND a.question_id = ? AND a.is_correct = 1 AND a.update_time > ?
                """, Integer.class, item.studentId().toString(), parseId(item.questionId()), since);
        int streak = 0;
        if (item.knowledgePointId() != null) {
            List<Boolean> flags = db.query("""
                    SELECT a.is_correct FROM t_student_answer a
                    JOIN t_question q ON q.id = a.question_id
                    WHERE a.student_code = ? AND q.knowledge_point_id = ? AND a.is_correct IS NOT NULL
                      AND a.update_time > ?
                    ORDER BY a.update_time, a.id
                    """, (rs, row) -> rs.getBoolean("is_correct"), item.studentId().toString(),
                    item.knowledgePointId(), since);
            streak = MistakeReviewRules.trailingCorrect(flags);
        }
        return new MistakeReviewRules.Evidence(questionDays == null ? 0 : questionDays, streak);
    }

    /** 同一错题同一天同一阶段是否已提交过；口径与 {@link #plan} 的槽位完成标记一致。 */
    private boolean duplicated(long mistakeId, String stage, LocalDate day) {
        Integer count = db.queryForObject("""
                SELECT COUNT(*) FROM t_mistake_review_log
                WHERE mistake_id = ? AND stage = ? AND DATE(answered_at) = ?
                """, Integer.class, mistakeId, stage, day);
        return count != null && count > 0;
    }

    private int count(String sql, Object... params) {
        Integer value = db.queryForObject(sql, Integer.class, params);
        return value == null ? 0 : value;
    }

    private static boolean earlier(LocalDateTime candidate, LocalDateTime current) {
        return current == null || candidate != null && candidate.isBefore(current);
    }

    private static Long parseId(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value.strip());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
