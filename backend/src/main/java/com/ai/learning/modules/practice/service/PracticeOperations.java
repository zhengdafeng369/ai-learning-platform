package com.ai.learning.modules.practice.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import com.ai.learning.framework.util.TextEncoding;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 练习批改任务的操作入口与诊断数据读取：重跑入队、单题识别反馈、停止批改、删除练习，
 * 以及从 t_practice_grading_source 中解析原卷检索、OCR 诊断、人工修改等辅助信息。
 *
 * <p>副作用与代价（改动前必读）：enqueue 与 enqueueRecognitionFeedback 会占用机构 AI 请求额度
 * （capacity.reserveAiRequest）与套餐重试额度（packageUsage.reserveGradingRetry），并在同一事务内把练习
 * 状态重置为 0（待处理）；cancel 会释放预留额度并把状态置 3；delete 会物理删除题目/作答/关联索引，
 * 且班级交卷记录存在时禁止删除。三者都先锁容量（capacity.lockForPractice），与上传路径保持同一加锁顺序。</p>
 *
 * <p>权限：SQL 内联了「平台账号 / 同租户 / 管理员 / 本人」的判断，返回 false 表示无权限或状态不允许，
 * 不抛异常；调用方据此返回友好提示。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PracticeOperations {
    private final com.ai.learning.modules.practice.SubjectAvailability subjects;
    private final JdbcTemplate db;
    private final PracticeService practices;
    private final com.ai.learning.modules.billing.PackageUsage packageUsage;
    private final com.ai.learning.modules.tenant.service.InstitutionCapacity capacity;

    @org.springframework.beans.factory.annotation.Value("${practice.trust-local-upload-proxy:false}")
    private boolean trustLocalUploadProxy;

    /**
     * 记录考试时间（可为空，为空时什么也不做）。仅在上传登记后调用一次，属于附属信息，不参与状态机。
     */
    public void recordExamTime(long practiceId, java.time.LocalDateTime examTime) {
        if (examTime != null) {
            db.update("UPDATE t_practice SET exam_time=? WHERE id=?", examTime, practiceId);
        }
    }

    /**
     * 记录上传来源 IP，用于风控与问题排查（只存字面量 IP，不存请求头原文）。
     *
     * <p>默认取 request.getRemoteAddr()；仅当开启 practice.trust-local-upload-proxy 且来源为本机时，
     * 才信任 X-AiLearn-Upload-IP 头（该头只有在可信代理场景下才可启用，否则可被伪造）。
     * 非合法 IP 字面量直接跳过，不写库。</p>
     */
    public void recordUploadOrigin(long practiceId, javax.servlet.http.HttpServletRequest request) {
        String address = request.getRemoteAddr();
        if (trustLocalUploadProxy && java.util.Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1").contains(address)) {
            String forwarded = request.getHeader("X-AiLearn-Upload-IP");
            if (org.springframework.util.StringUtils.hasText(forwarded)
                    && literalIp(forwarded)) {
                address = forwarded;
            }
        }
        if (address != null && literalIp(address)) {
            db.update("INSERT INTO t_practice_upload_origin(practice_id, source_ip) VALUES (?, ?)",
                    practiceId, address);
        }
    }

    private static boolean literalIp(String value) {
        if (!value.matches("[0-9A-Fa-f:.]{3,45}") || !value.contains(":") && !value.matches("(\\d{1,3}\\.){3}\\d{1,3}")) return false;
        try {
            java.net.InetAddress.getByName(value);
            return true;
        } catch (java.net.UnknownHostException e) {
            return false;
        }
    }

    /**
     * 把练习重新放回待批改队列（整卷重跑或单题重跑），成功返回 true。
     *
     * <p>准入条件全部在 UPDATE 的 WHERE 中一次判定：有权限（平台 / 同租户管理员 / 本人）、未删除、
     * 当前状态为已完成或失败（2/3）、未生成手写相似题、单题重跑时该题切片存在。
     * 通过后会清空 error_msg、重置 retry_count，并在同一事务里校验学科已开放、预占 AI 与套餐重试额度；
     * 任一失败则整体回滚（状态不会变成 0）。</p>
     *
     * @param questionId 为空表示整卷重跑；非空为单题重跑
     * @return false 表示无权限或状态不满足，调用方应提示而不是重试
     */
    @Transactional
    public boolean enqueue(Long id, Long questionId, PracticeAccess.Account account) {
        Long tenant = capacity.lockForPractice(id);
        boolean accepted = db.update("""
                UPDATE t_practice p
                SET status = 0, rerun_question_id = ?, retry_count = 0, error_msg = NULL,
                    graded_before = CASE WHEN ? IS NULL THEN 0 ELSE graded_before END,
                    update_time = NOW()
                WHERE p.id = ? AND (? OR (p.tenant_id <=> ? AND (? OR (p.user_id = ? AND (p.student_code = CAST(p.user_id AS CHAR)
                        OR EXISTS (SELECT 1 FROM t_user u WHERE u.id=p.user_id AND u.user_no=p.student_code AND u.deleted=0))))))
                  AND COALESCE(p.deleted, 0) = 0 AND p.status IN (2, 3)
                  AND NOT EXISTS (SELECT 1 FROM t_similar_written_review r WHERE r.graded_practice_id=p.id)
                  AND (? IS NULL OR EXISTS (
                        SELECT 1 FROM t_question q WHERE q.id = ? AND q.exam_activity_id = p.id
                          AND q.deleted = 0 AND NULLIF(q.crop_path, '') IS NOT NULL))
                """, questionId, questionId, id, account.platform(), account.tenant(), account.institutionAdmin(), account.user(), questionId, questionId) == 1;
        if (accepted) {
            subjects.requireOpen(practices.getById(id).getSubject());
            capacity.reserveAiRequest(tenant);
            packageUsage.reserveGradingRetry(id);
            log.info("练习重跑已受理 practiceId={}, questionId={}, tenantId={}, userId={}", id, questionId, tenant, account.user());
        } else {
            log.debug("练习重跑被拒绝 practiceId={}, questionId={}, userId={}", id, questionId, account.user());
        }
        return accepted;
    }

    public record RecognitionFeedback(long questionId, int version, int attempts, boolean pending, String outcome) {}

    public record OnlineReference(boolean found, String url) {}

    /**
     * 批量判断练习是否有「已核验的网上原卷」以及对应链接（仅平台账号使用）。
     *
     * <p>判定口径：只取最近一次 full_ocr 来源记录；某链接必须先出现过已成功抓取/解析的结果，
     * 之后又标记为 paper_checked，且为无用户信息的 https 地址，才算找到；
     * 其它链路一律视为未找到（Map 中仍会有该 practiceId 的 false 条目）。</p>
     *
     * @param ids 练习 ID 列表，空列表直接返回空 Map
     */
    public java.util.Map<Long, OnlineReference> onlineReferences(java.util.List<Long> ids) {
        if (ids.isEmpty()) return java.util.Map.of();
        var statuses = new java.util.HashMap<Long, OnlineReference>();
        var fetched = new java.util.HashMap<Long, java.util.Set<String>>();
        var params = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db);
        params.query("""
                SELECT s.practice_id, j.result, j.source
                FROM t_practice_grading_source s
                LEFT JOIN JSON_TABLE(s.details, '$.reference_completion[*]' COLUMNS(
                    step FOR ORDINALITY, result VARCHAR(60) PATH '$.result',
                    source VARCHAR(2048) PATH '$.source')) AS j ON TRUE
                WHERE s.practice_id IN (:ids) AND s.source_kind='full_ocr'
                  AND s.id = (SELECT MAX(latest.id) FROM t_practice_grading_source latest
                              WHERE latest.practice_id=s.practice_id AND latest.source_kind='full_ocr')
                ORDER BY s.practice_id, j.step
                """, java.util.Map.of("ids", ids), (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            long id = rs.getLong("practice_id");
            var status = statuses.computeIfAbsent(id, ignored -> new OnlineReference(false, null));
            String source = rs.getString("source");
            String result = rs.getString("result");
            if (source == null || result == null) return;
            if (result.equals("paper_checked") && publicHttps(source) && !status.found()) {
                // The matching URL must also have delivered a public file or preview.
                if (fetched.getOrDefault(id, java.util.Set.of()).contains(source)) {
                    statuses.put(id, new OnlineReference(true, source));
                }
            } else if (java.util.Set.of("parsed", "cached_public_text", "electronic_original").contains(result)) {
                fetched.computeIfAbsent(id, ignored -> new java.util.HashSet<>()).add(source);
            }
        });
        return statuses;
    }

    private static boolean publicHttps(String value) {
        try {
            var uri = java.net.URI.create(value);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * 取最近一次整卷 OCR 的逐题诊断文本（questionId → 诊断说明），只对平台与机构管理员下发。
     * 无诊断的题目不出现在 Map 中。
     */
    public java.util.Map<String, String> ocrDiagnostics(long practiceId) {
        var diagnostics = new java.util.HashMap<String, String>();
        db.query("""
                SELECT j.question_id, j.diagnostic
                FROM (SELECT details FROM t_practice_grading_source
                      WHERE practice_id=? AND source_kind='full_ocr' ORDER BY id DESC LIMIT 1) AS s
                JOIN JSON_TABLE(s.details, '$.questions[*]' COLUMNS(
                    question_id VARCHAR(32) PATH '$.question_id',
                    diagnostic VARCHAR(500) PATH '$.ocr_diagnostic')) AS j
                WHERE j.diagnostic IS NOT NULL AND j.diagnostic <> ''
                """, rs -> { diagnostics.put(rs.getString(1), rs.getString(2)); }, practiceId);
        return diagnostics;
    }

    /** 单题的题号/题型匹配结论与证据，来自最近一次整卷 OCR 的诊断明细。 */
    public record QuestionMatch(String matchOutcome, String reviewReasonCode, java.util.Map<String, Object> matching) {}

    /** 题号/题型匹配统计，用于管理员看板。 */
    public record MatchingStats(
            int days,
            long total,
            long matched,
            long matchedTypeOverridden,
            long matchedNumberInferred,
            long needsReview,
            long unmatched,
            long numberShiftCandidates,
            long typeConflicts,
            long modelFallback,
            long matchedByNumber,
            long matchedByContent,
            java.util.Map<String, Long> reviewReasons,
            java.util.Map<String, Long> typeSources,
            java.util.Map<String, Long> numberSources) {}

    /**
     * 汇总最近 N 天每个练习最近一次整卷 OCR 的匹配结论。
     *
     * <p>只统计带有匹配诊断字段的题目；平台账号跨租户统计，机构管理员限定本租户。</p>
     */
    public MatchingStats matchingStats(Long tenantId, boolean platform, int days) {
        int safeDays = Math.max(1, Math.min(365, days));
        java.time.LocalDateTime from = java.time.LocalDateTime.now().minusDays(safeDays);
        long[] counts = new long[11];
        java.util.Map<String, Long> reviewReasons = new java.util.HashMap<>();
        java.util.Map<String, Long> typeSources = new java.util.HashMap<>();
        java.util.Map<String, Long> numberSources = new java.util.HashMap<>();
        db.query("""
                SELECT j.match_outcome, j.review_reason_code, j.type_source, j.number_source,
                       j.type_compat, j.model_confidence, j.matched_by
                FROM t_practice_grading_source s
                JOIN t_practice p ON p.id = s.practice_id
                JOIN (SELECT practice_id, MAX(id) AS id FROM t_practice_grading_source
                      WHERE source_kind = 'full_ocr' GROUP BY practice_id) latest ON latest.id = s.id
                JOIN JSON_TABLE(s.details, '$.questions[*]' COLUMNS(
                    match_outcome VARCHAR(32) PATH '$.match_outcome',
                    review_reason_code VARCHAR(64) PATH '$.review_reason_code',
                    type_source VARCHAR(32) PATH '$.matching.type.source',
                    number_source VARCHAR(32) PATH '$.matching.number.source',
                    type_compat VARCHAR(32) PATH '$.matching.type.compat',
                    model_confidence DOUBLE PATH '$.matching.type.model_confidence',
                    matched_by VARCHAR(32) PATH '$.matching.reference.matched_by')) AS j
                WHERE s.created_at >= ?
                  AND (? = 1 OR p.tenant_id <=> ?)
                  AND (j.match_outcome IS NOT NULL OR j.review_reason_code IS NOT NULL
                       OR j.type_source IS NOT NULL OR j.number_source IS NOT NULL OR j.type_compat IS NOT NULL)
                """, rs -> {
            String outcome = rs.getString(1);
            String reason = rs.getString(2);
            String typeSource = rs.getString(3);
            String numberSource = rs.getString(4);
            String compat = rs.getString(5);
            double confidence = rs.getDouble(6);
            boolean hasConfidence = !rs.wasNull();
            String matchedBy = rs.getString(7);
            counts[0]++;
            if ("matched".equals(outcome)) counts[1]++;
            else if ("matched_type_overridden".equals(outcome)) counts[2]++;
            else if ("matched_number_inferred".equals(outcome)) counts[3]++;
            else if ("needs_review".equals(outcome)) counts[4]++;
            else if ("unmatched".equals(outcome)) counts[5]++;
            if ("number_shift_suspected".equals(reason)) counts[6]++;
            if ("type_conflict".equals(reason) || "type_conflict".equals(compat)) counts[7]++;
            if ("model".equals(typeSource) || hasConfidence) counts[8]++;
            if ("number".equals(matchedBy)) counts[9]++;
            else if ("content".equals(matchedBy)) counts[10]++;
            if (reason != null && !reason.isBlank()) reviewReasons.merge(reason, 1L, Long::sum);
            if (typeSource != null && !typeSource.isBlank()) typeSources.merge(typeSource, 1L, Long::sum);
            if (numberSource != null && !numberSource.isBlank()) numberSources.merge(numberSource, 1L, Long::sum);
        }, java.sql.Timestamp.valueOf(from), platform ? 1 : 0, tenantId);
        return new MatchingStats(safeDays, counts[0], counts[1], counts[2], counts[3], counts[4], counts[5],
                counts[6], counts[7], counts[8], counts[9], counts[10], reviewReasons, typeSources, numberSources);
    }

    /**
     * 取最近一次整卷 OCR 的逐题匹配证据（questionId → 结论与证据），只对管理角色下发。
     * 无匹配字段的旧记录不会出现在 Map 中。
     */
    public java.util.Map<String, QuestionMatch> matchEvidence(long practiceId) {
        var matches = new java.util.HashMap<String, QuestionMatch>();
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        db.query("""
                SELECT j.question_id, j.match_outcome, j.review_reason_code, j.matching
                FROM (SELECT details FROM t_practice_grading_source
                      WHERE practice_id=? AND source_kind='full_ocr' ORDER BY id DESC LIMIT 1) AS s
                JOIN JSON_TABLE(s.details, '$.questions[*]' COLUMNS(
                    question_id VARCHAR(32) PATH '$.question_id',
                    match_outcome VARCHAR(32) PATH '$.match_outcome',
                    review_reason_code VARCHAR(64) PATH '$.review_reason_code',
                    matching JSON PATH '$.matching')) AS j
                WHERE j.match_outcome IS NOT NULL OR j.review_reason_code IS NOT NULL OR j.matching IS NOT NULL
                """, rs -> {
                    java.util.Map<String, Object> matching = null;
                    String raw = rs.getString(4);
                    if (raw != null && !raw.isBlank()) {
                        try {
                            matching = mapper.readValue(raw, new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {});
                        } catch (Exception ignored) {
                            // 证据 JSON 损坏时仍返回结论字段，不影响结果页展示
                        }
                    }
                    matches.put(rs.getString(1), new QuestionMatch(rs.getString(2), rs.getString(3), matching));
                }, practiceId);
        return matches;
    }

    /**
     * 取最近一次整卷 OCR 记录的「原始展示题干」（questionId → 文本，已做乱码修复），
     * 用于人工改过题干后仍能展示识别原貌。
     */
    public java.util.Map<String, String> originalDisplayContent(long practiceId) {
        var originals = new java.util.HashMap<String, String>();
        db.query("""
                SELECT j.question_id, j.content
                FROM (SELECT details FROM t_practice_grading_source
                      WHERE practice_id=? AND source_kind='full_ocr' ORDER BY id DESC LIMIT 1) AS s
                JOIN JSON_TABLE(s.details, '$.questions[*]' COLUMNS(
                    question_id VARCHAR(32) PATH '$.question_id',
                    content VARCHAR(16000) PATH '$.original_display_content')) AS j
                WHERE j.content IS NOT NULL AND j.content <> ''
                """, rs -> { originals.put(rs.getString(1), TextEncoding.repairMojibake(rs.getString(2))); }, practiceId);
        return originals;
    }

    /**
     * 取被人工修改过题干的题目 ID 集合。
     *
     * <p>口径：只统计识别源为 manual_review 且 content_edited = true，并且发生在最近一次整卷 OCR
     * 或该题重跑之后的记录；更早的人工修改视为已被覆盖，不计入。</p>
     */
    public java.util.Set<String> manuallyEditedQuestionIds(long practiceId) {
        return new java.util.HashSet<>(db.queryForList("""
                SELECT DISTINCT CAST(s.question_id AS CHAR)
                FROM t_practice_grading_source s
                WHERE s.practice_id=? AND s.source_kind='manual_review'
                  AND JSON_EXTRACT(s.details, '$.content_edited') = true
                  AND s.id > COALESCE((SELECT MAX(r.id) FROM t_practice_grading_source r
                    WHERE r.practice_id=s.practice_id AND (r.source_kind='full_ocr'
                      OR (r.source_kind='question_rerun' AND r.question_id=s.question_id))), 0)
                """, String.class, practiceId));
    }

    public record GradingIssue(String step, String reason) {}

    /**
     * 取最近一次整卷批改中与「参考答案补全」相关的检索事件（形如 source:outcome），
     * 供结果页解释「为什么没有拿到标准答案」。
     */
    public java.util.List<String> referenceSearchEvents(long practiceId) {
        return db.queryForList("""
                SELECT DISTINCT CONCAT(j.source, ':', j.outcome)
                FROM (SELECT details FROM t_practice_grading_source
                      WHERE practice_id=? AND source_kind='full_ocr' ORDER BY id DESC LIMIT 1) AS s
                JOIN JSON_TABLE(s.details, '$.reference_completion[*]' COLUMNS(
                    source VARCHAR(2048) PATH '$.source', outcome VARCHAR(60) PATH '$.result')) AS j
                WHERE j.source IN ('local_catalog', 'web_search', 'web') OR j.outcome IN ('paper_not_verified', 'paper_checked')
                   OR j.outcome LIKE 'http_%' OR j.outcome IN ('original_unreadable', 'no_public_exam_text')
                """, String.class, practiceId);
    }

    /**
     * 根据题目的判定状态与诊断信息，归纳出可展示的「为什么这道题没被判出来」问题列表。
     *
     * <p>只对未判分或未作答的题目生成条目；正常判分的题一律返回空列表。
     * 条目按切题/题干识别、作答识别、原卷答案补全、批改依据四类归并，文案直接面向用户，
     * 因此不要在此拼接堆栈或内部错误码。</p>
     *
     * @param referenceIssue 原卷检索结论（由调用方根据 referenceSearchEvents 生成），可为 null；
     *                       为 null 时不会输出「原卷与答案补全」类问题
     * @return 问题列表，可能为空
     */
    public static java.util.List<GradingIssue> gradingIssues(
            com.ai.learning.modules.question.vo.QuestionVO question, String referenceIssue) {
        var issues = new java.util.ArrayList<GradingIssue>();
        String reason = java.util.Objects.toString(question.getErrorReason(), "");
        String ocr = java.util.Objects.toString(question.getOcrDiagnostic(), "");
        boolean ungraded = "ungraded".equals(question.getGradeStatus());
        boolean noResponse = reason.equals("未作答") || reason.equals("未识别到完整有效作答");
        if (!ungraded && !noResponse) return issues;

        boolean emptyStem = question.getContent() == null || question.getContent().isBlank();
        if (emptyStem || ocr.contains("切题") || ocr.contains("题号")) {
            issues.add(new GradingIssue("切题与题干识别", emptyStem ? "系统没有读出这道题的题干。" + ocr.replace("，待复核", "") : ocr));
        } else if (ocr.contains("阅读原文") || ocr.contains("区域内图表") || ocr.startsWith("印刷选项")) {
            issues.add(new GradingIssue("题干与材料识别", ocr));
        }
        boolean responseUnclear = reason.contains("学生选项无法") || reason.contains("未能确认答题卡作答")
                || reason.startsWith("整卷题干和作答识别不足") || reason.contains("无法确认是否空白")
                || reason.contains("未识别到完整有效作答") || reason.contains("切片补读失败")
                || reason.startsWith("DeepSeek 未确认本切片") || reason.contains("作答补读失败");
        if (ungraded && (responseUnclear || noResponse)) {
            issues.add(new GradingIssue("学生作答识别", ocr.isBlank() ? reason : ocr));
        } else if (noResponse && !"blank".equals(question.getGradeStatus())) {
            issues.add(new GradingIssue("学生作答识别", "旧记录未得到可用于批改的作答，请查看原图核对是否空白。"));
        }
        boolean missingAnswer = question.getCorrectAnswer() == null || question.getCorrectAnswer().isBlank();
        if (missingAnswer && referenceIssue != null) {
            issues.add(new GradingIssue("原卷与答案补全", referenceIssue));
        }
        if (ungraded && !responseUnclear || missingAnswer && !emptyStem && !ungraded) {
            boolean modelFailed = reason.contains("DeepSeek") || reason.contains("复算") || reason.contains("模型");
            issues.add(new GradingIssue(modelFailed ? "批改接口与校验" : "批改依据",
                    ungraded && !reason.isBlank() ? reason : "没有保存可用的标准答案。"));
        }
        return issues;
    }

    /**
     * 取该练习每道题的识别反馈状态（版本、已尝试次数、是否处理中、结论）。
     * 没有反馈记录的题目按「版本 1、0 次、未处理」返回，因此条目数与题目数一致。
     */
    public java.util.List<RecognitionFeedback> recognitionFeedback(long practiceId) {
        return db.query("""
                SELECT q.id, COALESCE(f.version,1), COALESCE(f.attempts,0), COALESCE(f.pending,FALSE), f.outcome
                FROM t_question q LEFT JOIN t_question_recognition_feedback f ON f.question_id=q.id AND f.practice_id=q.exam_activity_id
                WHERE q.exam_activity_id=? AND q.deleted=0 AND q.page_no>0
                """, (rs, row) -> new RecognitionFeedback(rs.getLong(1), rs.getInt(2), rs.getInt(3),
                rs.getBoolean(4), rs.getString(5)), practiceId);
    }

    /**
     * 就某个识别版本提交「识别有误」的反馈，把练习重新置为待批改并只重识别该题。
     *
     * <p>准入与幂等：练习必须未删除、状态为 2/3、未生成手写相似题；反馈行必须已存在、
     * 指定版本号匹配、当前不在处理中且尝试次数小于 3 —— 任一不满足返回 false（重复提交安全，不会重复占额度）。
     * 成功后在同一事务内：清空该题作答的得分与判定（标记为待确认）、删除复用索引与整卷 OCR 缓存、
     * 重置练习状态与总分，并预占 AI 请求额度与套餐重试额度。</p>
     *
     * @param version 结果页展示的当前识别版本号，必须与库中一致，否则视为过期请求
     * @return true 表示已受理，异步重新识别
     */
    @Transactional
    public boolean enqueueRecognitionFeedback(long practiceId, long questionId, int version) {
        Long tenant = capacity.lockForPractice(practiceId);
        var status = db.query("""
                SELECT status FROM t_practice WHERE id=? AND COALESCE(deleted,0)=0
                  AND NOT EXISTS (SELECT 1 FROM t_similar_written_review WHERE graded_practice_id=?)
                FOR UPDATE
                """, rs -> rs.next() ? rs.getInt(1) : null, practiceId, practiceId);
        if (status == null || (status != 2 && status != 3)) return false;
        db.update("""
                INSERT IGNORE INTO t_question_recognition_feedback(question_id, practice_id)
                SELECT q.id, q.exam_activity_id FROM t_question q WHERE q.id=? AND q.exam_activity_id=?
                  AND q.deleted=0 AND q.page_no>0 AND EXISTS (
                    SELECT 1 FROM t_student_answer a JOIN t_practice p ON p.id=a.exam_activity_id
                    WHERE a.question_id=q.id AND a.exam_activity_id=q.exam_activity_id AND a.student_code=p.student_code)
                """, questionId, practiceId);
        int accepted = db.update("""
                UPDATE t_question_recognition_feedback SET attempts=attempts+1, pending=TRUE, outcome=NULL
                WHERE question_id=? AND practice_id=? AND version=? AND pending=FALSE AND attempts<3
                  AND EXISTS (SELECT 1 FROM t_question WHERE id=? AND exam_activity_id=? AND deleted=0)
                """, questionId, practiceId, version, questionId, practiceId);
        if (accepted != 1) return false;
        subjects.requireOpen(practices.getById(practiceId).getSubject());
        capacity.reserveAiRequest(tenant);
        packageUsage.reserveGradingRetry(practiceId);
        db.update("""
                UPDATE t_student_answer a JOIN t_practice p ON p.id=a.exam_activity_id AND p.student_code=a.student_code
                SET a.obtain_score=NULL, a.is_correct=NULL, a.grade_status='ungraded',
                    a.error_reason='识别结果待重新确认，得分暂定', a.update_time=NOW()
                WHERE a.exam_activity_id=? AND a.question_id=?
                """, practiceId, questionId);
        db.update("DELETE FROM t_practice_reuse_index WHERE practice_id=? AND question_id=?", practiceId, questionId);
        db.update("DELETE FROM t_practice_paper_ocr_cache WHERE practice_id=?", practiceId);
        db.update("""
                UPDATE t_practice SET status=0, rerun_question_id=?, retry_count=0, error_msg=NULL,
                    student_score=NULL, update_time=NOW() WHERE id=?
                """, questionId, practiceId);
        return true;
    }

    /**
     * 停止批改：把待批改（0）或批改中（1）的练习置为失败（3），并释放套餐额度。
     *
     * @return false 表示无权限或当前状态不允许停止
     */
    @Transactional
    public boolean cancel(Long id, PracticeAccess.Account account) {
        // 允许取消"待批改(0)"和"批改中(1)"的任务，统一标记为失败，前端即可脱离处理状态。
        // Python scanner 下次心跳发现 grading_claim 已清空也不会再处理；
        // 待批改任务因未被领取，直接置 status=3 即可从待处理队列移除。
        // 设置 finish_time 和 graded_before=1，让前端详情按钮可点击（finish_time IS NOT NULL）
        int updated = db.update("""
                UPDATE t_practice
                SET status = 3, error_msg = '用户手动停止批改',
                    grading_claim = NULL, grading_heartbeat_at = NULL,
                    graded_before = 1, finish_time = COALESCE(finish_time, NOW()),
                    update_time = NOW()
                WHERE id = ? AND status IN (0, 1) AND COALESCE(deleted, 0) = 0
                  AND (? OR (tenant_id <=> ? AND (? OR user_id = ?)))
                """, id, account.platform(), account.tenant(), account.institutionAdmin(), account.user());
        if (updated == 0) return false;
        // 释放预留的计费额度
        packageUsage.releaseGrading(id);
        log.info("练习批改已手动停止 practiceId={}, tenantId={}, userId={}", id, account.tenant(), account.user());
        return true;
    }

    /**
     * 彻底删除练习及其派生数据（题目、作答、知识点关联、识别反馈、复用索引、OCR 缓存、图片记录）。
     *
     * <p>批改中的练习会先被停止（置 3 并释放额度）再删除；删除前对同一行加 FOR UPDATE，
     * 与扫描器领取任务的加锁顺序一致，避免删除与批改并发。若该练习存在班级试卷交卷记录，
     * 抛 BusinessException 拒绝删除（需保留交卷痕迹，改用整卷重跑）。
     *
     * @return false 表示无权限或练习不存在
     */
    @Transactional
    public boolean delete(Long id, PracticeAccess.Account account) {
        // 批改中(status=1)的任务：先 cancel 停止批改，再继续删除流程
        // cancel 会把 status 改为 3、清空 grading_claim/heartbeat，Python 端下次心跳感知后退出
        var processing = db.query("""
                SELECT id FROM t_practice
                WHERE id = ? AND COALESCE(deleted, 0) = 0 AND status = 1
                  AND (? OR (tenant_id <=> ? AND (? OR user_id = ?)))
                """, (rs, n) -> rs.getLong(1), id,
                account.platform(), account.tenant(), account.institutionAdmin(), account.user());
        if (!processing.isEmpty()) {
            int cancelled = db.update("""
                    UPDATE t_practice
                    SET status = 3, error_msg = '用户删除前手动停止批改',
                        grading_claim = NULL, grading_heartbeat_at = NULL, update_time = NOW()
                    WHERE id = ? AND status = 1
                    """, id);
            if (cancelled == 0) return false;
            packageUsage.releaseGrading(id);
            log.info("练习删除前已停止批改 practiceId={}, userId={}", id, account.user());
        }
        // Lock the same row that the scanner locks when it claims a task.
        var allowed = db.query("""
                SELECT id FROM t_practice WHERE id = ? AND (? OR (tenant_id <=> ? AND (? OR (user_id = ? AND (student_code = CAST(user_id AS CHAR)
                    OR EXISTS (SELECT 1 FROM t_user u WHERE u.id=t_practice.user_id AND u.user_no=t_practice.student_code AND u.deleted=0))))))
                  AND COALESCE(deleted, 0) = 0 AND status <> 1 FOR UPDATE
                """, (rs, n) -> rs.getLong(1), id, account.platform(), account.tenant(), account.institutionAdmin(), account.user());
        if (allowed.isEmpty()) return false;
        if (!db.queryForList("SELECT practice_id FROM t_class_paper_submission WHERE practice_id=?", Long.class, id).isEmpty()) {
            throw new com.ai.learning.framework.exception.BusinessException("班级试卷交卷记录需保留，可使用重跑整卷");
        }
        db.update("DELETE FROM t_question_recognition_feedback WHERE practice_id=?", id);
        db.update("DELETE FROM t_practice_reuse_index WHERE practice_id=?", id);
        db.update("DELETE FROM t_practice_paper_ocr_cache WHERE practice_id=?", id);
        db.update("DELETE FROM t_question_knowledge WHERE question_id IN (SELECT id FROM t_question WHERE exam_activity_id = ?)", id);
        db.update("DELETE FROM t_student_answer WHERE exam_activity_id = ?", id);
        db.update("DELETE FROM t_question WHERE exam_activity_id = ?", id);
        packageUsage.releaseGrading(id);
        practices.deletePracticeWithImages(id);
        log.info("练习及其派生数据已删除 practiceId={}, tenantId={}, userId={}", id, account.tenant(), account.user());
        return true;
    }
}
