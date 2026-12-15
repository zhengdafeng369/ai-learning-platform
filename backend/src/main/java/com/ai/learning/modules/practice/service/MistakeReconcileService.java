package com.ai.learning.modules.practice.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 错题对账：把「已批改且判错」的作答幂等登记进错题状态表 t_mistake_item。
 * <p>
 * 批改结果由 Python 服务直接写 t_student_answer，Java 侧没有批改链路可埋点，因此改为后台对账：
 * 一条 INSERT ... SELECT ... ON DUPLICATE KEY UPDATE 覆盖全量或增量，重复执行不产生副作用。
 * 判错口径直接复用 {@link LearningHistory#MISTAKE}，与错题集派生查询保持一致。
 * <p>
 * 学生归一化按三级回连 t_user：先按 student_code 直接当 t_user.id，再按「练习归属人 + user_no」，
 * 最后兜底按 t_user.user_no 单独的等值匹配（t_user.user_no 全局唯一）。三级都以租户、角色与
 * 逻辑删除为前置条件，解析不出真实学生时整行跳过，不会写入无主记录。
 * <p>
 * 对账只增不删：人工改判或重批后不再判错的条目仍留在表里作为历史，状态只由复习事件推进，
 * 排期侧用 {@link LearningHistory#STILL_MISTAKE} 把这类条目过滤掉。
 */
@Slf4j
@Service
public class MistakeReconcileService {

    /** 判错口径：与错题集派生查询共用 MISTAKE，另按错题集口径排除空白作答。 */
    private static final String WRONG = "COALESCE(a.grade_status,'') <> 'blank' AND " + LearningHistory.MISTAKE;

    /** 增量下界：新批改看完成时间，重批改看作答更新时间，两者取大，保证重批后的改判也能被覆盖。 */
    private static final String SINCE = "AND GREATEST(p.finish_time, COALESCE(a.update_time, p.finish_time)) >= ?";

    /**
     * 对账 SQL 模板：两个占位分别放判错口径与可选的增量下界。
     * 插入取值为空时补展示字段，ON DUPLICATE KEY UPDATE 不碰 state、fixed_at、dormant_at、
     * last_review_at、relapse_count 与 first_wrong_time，状态只能由复习事件推进。
     * <p>
     * 学生归一化的三条路径：
     * 1. enrolled：student_code 就是 t_user.id（学生自己上传的练习）；
     * 2. legacy：student_code 是练习归属人的 user_no（历史编号规则）；
     * 3. fallback：user_no 全局唯一，前两条都不成立时按 user_no 单独匹配，覆盖「练习由教师代传、
     *    t_practice.user_id 不是学生本人」的情况。三条都要求租户一致、角色为学生且未删除，
     *    因此兜底只会命中真实存在的学生账号。
     */
    private static final String TEMPLATE = """
            INSERT INTO t_mistake_item (tenant_id, student_id, question_id, practice_id, subject,
                knowledge_point_id, knowledge_point_name, first_wrong_time, state, relapse_count,
                created_time, updated_time)
            SELECT p.tenant_id, COALESCE(enrolled.id, legacy.id, fallback.id), a.question_id, p.id, p.subject,
                   q.knowledge_point_id, kp.name, p.finish_time, ?, 0, ?, ?
            FROM t_practice p
            JOIN t_student_answer a ON a.exam_activity_id = p.id AND a.student_code = p.student_code
            JOIN t_question q ON q.id = a.question_id AND q.exam_activity_id = p.id AND q.deleted = 0
            LEFT JOIN t_knowledge_point kp ON kp.id = q.knowledge_point_id
            LEFT JOIN t_user enrolled ON enrolled.id = CAST(p.student_code AS UNSIGNED)
                AND CAST(enrolled.id AS CHAR) = p.student_code AND enrolled.tenant_id <=> p.tenant_id
                AND enrolled.role = 'STUDENT' AND enrolled.deleted = 0
            LEFT JOIN t_user legacy ON enrolled.id IS NULL AND legacy.id = p.user_id
                AND legacy.user_no = p.student_code AND legacy.tenant_id <=> p.tenant_id
                AND legacy.role = 'STUDENT' AND legacy.deleted = 0
            LEFT JOIN t_user fallback ON enrolled.id IS NULL AND legacy.id IS NULL
                AND fallback.user_no = p.student_code AND fallback.tenant_id <=> p.tenant_id
                AND fallback.role = 'STUDENT' AND fallback.deleted = 0
            WHERE COALESCE(p.deleted,0) = 0 AND p.finish_time IS NOT NULL
              AND COALESCE(enrolled.id, legacy.id, fallback.id) IS NOT NULL
              AND %s
              %s
            ON DUPLICATE KEY UPDATE
                updated_time = VALUES(updated_time),
                subject = COALESCE(NULLIF(t_mistake_item.subject,''), VALUES(subject)),
                knowledge_point_id = COALESCE(t_mistake_item.knowledge_point_id, VALUES(knowledge_point_id)),
                knowledge_point_name = COALESCE(NULLIF(t_mistake_item.knowledge_point_name,''),
                    VALUES(knowledge_point_name))
            """;

    private static final String FULL_SQL = TEMPLATE.formatted(WRONG, "");
    private static final String SINCE_SQL = TEMPLATE.formatted(WRONG, SINCE);

    /** 窗口下限：即使对账间隔很短，也至少回看 1 小时，避免因时钟漂移漏账。 */
    private static final long MIN_WINDOW_MINUTES = 60;

    private final JdbcTemplate db;
    private final boolean enabled;
    private final long intervalMs;
    private final long windowMinutes;

    public MistakeReconcileService(JdbcTemplate db,
            @Value("${practice.mistake-reconcile-enabled:true}") boolean enabled,
            @Value("${practice.mistake-reconcile-interval-ms:300000}") long intervalMs,
            @Value("${practice.mistake-reconcile-window-minutes:0}") long windowMinutes) {
        this.db = db;
        this.enabled = enabled;
        this.intervalMs = intervalMs;
        this.windowMinutes = windowMinutes;
    }

    /**
     * 计算本轮增量窗口（分钟）：0 表示全量对账，返回 0；
     * 否则取「配置值」与「两倍间隔、1 小时」中的较大者——间隔调大时窗口自动跟上，不会漏账。
     */
    static long effectiveWindowMinutes(long intervalMs, long configuredMinutes) {
        if (configuredMinutes <= 0) {
            return 0;
        }
        long byInterval = Math.round(intervalMs / 60000d * 2);
        return Math.max(configuredMinutes, Math.max(byInterval, MIN_WINDOW_MINUTES));
    }

    /** 全量对账：扫描全部已批改练习，把判错的作答登记进错题状态表，返回影响行数。 */
    @Transactional(rollbackFor = Exception.class)
    public int reconcile() {
        var now = LocalDateTime.now(MistakeReviewRules.ZONE);
        return db.update(FULL_SQL, MistakeReviewRules.PENDING, now, now);
    }

    /**
     * 增量对账：同一 SQL 加时间下界，用于定时任务与历史回填。
     * since 为空时退化为全量，便于管理端用同一个入口触发。
     */
    @Transactional(rollbackFor = Exception.class)
    public int reconcileSince(LocalDateTime since) {
        var now = LocalDateTime.now(MistakeReviewRules.ZONE);
        if (since == null) {
            return db.update(FULL_SQL, MistakeReviewRules.PENDING, now, now);
        }
        return db.update(SINCE_SQL, MistakeReviewRules.PENDING, now, now, since);
    }

    /**
     * 定时对账，复用项目已有的 Spring 调度（{@code PracticeSocketConfig} 上的 @EnableScheduling）。
     * 间隔由 practice.mistake-reconcile-interval-ms 控制，窗口见 {@link #effectiveWindowMinutes}；
     * 窗口配成 0 时每轮全量对账。开关关闭时直接跳过。
     * 方法自身带事务，避免自调用绕过 reconcileSince 的事务代理。
     */
    @Scheduled(fixedDelayString = "${practice.mistake-reconcile-interval-ms:300000}")
    @Transactional(rollbackFor = Exception.class)
    public void scheduledReconcile() {
        if (!enabled) {
            return;
        }
        long window = effectiveWindowMinutes(intervalMs, windowMinutes);
        try {
            // 窗口为 0 表示全量：数据量不大时最稳，也不会因间隔调整而漏账。
            int rows = window == 0 ? reconcile()
                    : reconcileSince(LocalDateTime.now(MistakeReviewRules.ZONE).minusMinutes(window));
            if (rows > 0) {
                log.debug("错题对账完成，影响 {} 行，窗口 {} 分钟", rows, window);
            }
        } catch (RuntimeException e) {
            log.warn("错题对账失败，等待下一轮重试", e);
        }
    }
}
