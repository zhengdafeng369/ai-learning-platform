package com.ai.learning.modules.practice.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.practice.entity.ReportFollowup;
import com.ai.learning.modules.practice.mapper.ReportFollowupMapper;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.service.UserService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 家长报告回执：家长对某份学情报告标记已读、写下家庭约定并回顾结果。
 * 周期口径沿用学情报告的起止计算，同一学生同一周期同一学科只有一行。
 */
@Service
@RequiredArgsConstructor
public class ReportFollowupService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Set<String> PERIODS = Set.of("week", "month", "quarter");
    private static final Set<String> RESULTS = Set.of("done", "partial", "none");
    private static final Pattern TAGS = Pattern.compile("<[^<>]{0,200}>");
    private static final int TEXT_LIMIT = 200;
    private static final int DEFAULT_LIMIT = 8;
    private static final int MAX_LIMIT = 20;
    /** 同一周期每天最多写入次数，超出静默忽略。 */
    private static final int DAILY_WRITES = 5;

    private final ReportFollowupMapper followups;
    private final UserService users;

    /** 每日写入次数，键为 学生+周期+学科+回执类型，单实例部署。 */
    private final Map<String, long[]> dailyWrites = new ConcurrentHashMap<>();

    /** 回执归属：由凭据解析得到，客户端不能指定学生。 */
    public record Target(Long tenantId, Long studentId, String periodKey, String subject, String studentName) {}

    public record Action(String text, String at) {}
    public record Review(String result, String text, String at) {}
    public record State(String viewedAt, int viewCount, Action action, Review review,
                        String periodKey, String periodLabel, String subject, String subjectName) {}
    public record Summary(int periods, int viewed, int actioned, int reviewed, Integer doneRate) {}
    public record History(String studentName, int windowDays, Summary summary, List<State> items) {}

    /** 用凭据解析结果定位回执；周期标识与学情报告同源。 */
    public Target target(ReportShareAccess.Share share) {
        return target(share.tenant(), share.student(), share.period(), share.week(), share.subject(), share.name());
    }

    /**
     * 由机构、学生、周期参数构造回执归属与周期标识。
     * <p>
     * 纯参数归一，不写库。周期编码未知取值一律按周报处理，周期标识直接复用学情报告的 periodKey 口径，
     * 保证回执与报告指向同一周期；学科为空时表示全科。
     *
     * @param tenantId    机构 ID，可为 null（后续写库时按学生账号所属机构回填）
     * @param studentId   学生 ID
     * @param period      周期类型 week/month/quarter
     * @param anchor      周期锚点日期（该周期内任意一天）
     * @param subject     学科编码，null 视为全科
     * @param studentName 学生姓名，仅用于展示
     * @return 回执归属
     */
    public Target target(Long tenantId, Long studentId, String period, LocalDate anchor, String subject,
                         String studentName) {
        String key = WeeklyStudyReport.periodKey(period(period), anchor);
        return new Target(tenantId, studentId, key, subject == null ? "" : subject.strip(), studentName);
    }

    /** 读取当前回执状态，没有记录时返回空状态。 */
    public State state(Target target) {
        return render(target.periodKey(), target.subject(),
                followups.selectByKey(target.studentId(), target.periodKey(), target.subject()));
    }

    /**
     * 按事件写入回执并返回最新状态。已读同一天只计数一次；
     * 约定与回顾为覆盖写，每个周期每天最多 5 次，超出静默忽略。
     */
    public State record(Target target, String event, String text, String result, String ipHash) {
        String cleaned = text == null ? null : clean(text);
        switch (event == null ? "" : event.strip()) {
            case "view" -> writeView(target, ipHash);
            case "action" -> {
                if (allowWrite(target, "action")) writeAction(target, cleaned, ipHash);
            }
            case "review" -> {
                if (allowWrite(target, "review")) writeReview(target, result(result), cleaned, ipHash);
            }
            default -> throw new BusinessException("回执类型不正确");
        }
        return state(target);
    }

    /** 该生近 N 条有内容的回执，周期起始日倒序，附汇总。 */
    public History history(Target target, int limit, String subject) {
        int size = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        String filter = subject == null || subject.isBlank() ? null : subject.strip();
        List<ReportFollowup> rows = followups.listByStudent(target.studentId(), filter, size);
        List<State> items = rows.stream()
                .map(row -> render(row.getPeriodKey(), row.getSubject() == null ? "" : row.getSubject(), row))
                .toList();
        int viewed = (int) rows.stream().filter(row -> row.getViewedAt() != null).count();
        int actioned = (int) rows.stream().filter(row -> filled(row.getActionText())).count();
        int reviewed = (int) rows.stream().filter(row -> filled(row.getReviewResult())).count();
        long done = rows.stream().filter(row -> "done".equals(row.getReviewResult())).count();
        Integer doneRate = reviewed == 0 ? null : Math.round(done * 100f / reviewed);
        return new History(target.studentName(), windowDays(items),
                new Summary(items.size(), viewed, actioned, reviewed, doneRate), items);
    }

    /** IP 摘要，表中只保存摘要，不保存明文地址。 */
    public static String ipHash(String ip) {
        return DigestUtils.md5DigestAsHex(String.valueOf(ip).getBytes(StandardCharsets.UTF_8));
    }

    private void writeView(Target target, String ipHash) {
        LocalDateTime now = LocalDateTime.now(ZONE).withNano(0);
        ReportFollowup row = base(target, now, ipHash);
        row.setViewedAt(now);
        row.setViewDate(now.toLocalDate());
        row.setViewCount(1);
        followups.upsertView(row);
    }

    private void writeAction(Target target, String text, String ipHash) {
        LocalDateTime now = LocalDateTime.now(ZONE).withNano(0);
        ReportFollowup row = base(target, now, ipHash);
        row.setActionText(text == null ? "" : text);
        row.setActionAt(now);
        followups.upsertAction(row);
    }

    private void writeReview(Target target, String result, String text, String ipHash) {
        LocalDateTime now = LocalDateTime.now(ZONE).withNano(0);
        ReportFollowup row = base(target, now, ipHash);
        row.setReviewResult(result);
        row.setReviewText(text == null ? "" : text);
        row.setReviewAt(now);
        followups.upsertReview(row);
    }

    private ReportFollowup base(Target target, LocalDateTime now, String ipHash) {
        ReportFollowup row = new ReportFollowup();
        row.setId(IdWorker.getId());
        row.setTenantId(tenant(target));
        row.setStudentId(target.studentId());
        row.setPeriodKey(target.periodKey());
        row.setSubject(target.subject());
        row.setIpHash(ipHash);
        row.setCreateTime(now);
        row.setUpdateTime(now);
        return row;
    }

    /** 机构列不允许为空，独立学生按账号本身的机构回填。 */
    private Long tenant(Target target) {
        if (target.tenantId() != null) return target.tenantId();
        User user = users.getById(target.studentId());
        return user == null || user.getTenantId() == null ? 0L : user.getTenantId();
    }

    private boolean allowWrite(Target target, String event) {
        long day = LocalDate.now(ZONE).toEpochDay();
        long[] slot = dailyWrites.computeIfAbsent(
                target.studentId() + "|" + target.periodKey() + "|" + target.subject() + "|" + event,
                key -> new long[]{day, 0});
        synchronized (slot) {
            if (slot[0] != day) {
                slot[0] = day;
                slot[1] = 0;
            }
            if (slot[1] >= DAILY_WRITES) return false;
            slot[1]++;
            return true;
        }
    }

    private State render(String periodKey, String subject, ReportFollowup row) {
        String[] parts = String.valueOf(periodKey).split("\\|");
        String label = parts.length >= 2 ? parts[0] + " 至 " + parts[1] : String.valueOf(periodKey);
        String actionText = row == null ? null : blankToNull(row.getActionText());
        String reviewResult = row == null ? null : blankToNull(row.getReviewResult());
        return new State(
                row == null || row.getViewedAt() == null ? null : STAMP.format(row.getViewedAt()),
                row == null || row.getViewCount() == null ? 0 : row.getViewCount(),
                actionText == null ? null : new Action(actionText,
                        row.getActionAt() == null ? null : STAMP.format(row.getActionAt())),
                reviewResult == null ? null : new Review(reviewResult, blankToNull(row.getReviewText()),
                        row.getReviewAt() == null ? null : STAMP.format(row.getReviewAt())),
                String.valueOf(periodKey), label, subject == null ? "" : subject,
                subject == null || subject.isBlank() ? "全科" : ReportShareAccess.subjectName(subject));
    }

    /** 覆盖条数从最早一条的周期起始日算到今天，无记录时为 0。 */
    private int windowDays(List<State> items) {
        if (items.isEmpty()) return 0;
        String key = items.get(items.size() - 1).periodKey();
        try {
            LocalDate from = LocalDate.parse(key.split("\\|")[0]);
            return (int) ChronoUnit.DAYS.between(from, LocalDate.now(ZONE)) + 1;
        } catch (RuntimeException error) {
            return 0;
        }
    }

    /** 周期编码归一，未知取值按周报处理。 */
    private static String period(String period) {
        String value = period == null ? "" : period.strip();
        return PERIODS.contains(value) ? value : "week";
    }

    private static String result(String result) {
        String value = result == null ? "" : result.strip();
        return RESULTS.contains(value) ? value : "none";
    }

    /** 去除 HTML 标签与控制字符，压平空白并截断到 200 字。 */
    private static String clean(String text) {
        String plain = TAGS.matcher(text).replaceAll("");
        String flat = plain.replaceAll("\\p{Cntrl}+", " ").replaceAll("\\s+", " ").strip();
        return flat.length() <= TEXT_LIMIT ? flat : flat.substring(0, TEXT_LIMIT);
    }

    private static boolean filled(String text) {
        return text != null && !text.isBlank();
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }
}
