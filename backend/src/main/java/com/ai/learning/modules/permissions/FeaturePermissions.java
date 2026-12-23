package com.ai.learning.modules.permissions;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.billing.BillingService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.AntPathMatcher;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 角色级功能权限（角色 + 功能点）的唯一判定入口，规则存于 t_role_feature_permission。
 *
 * <p>权限模型只有三个可授权角色（ADMIN / TEACHER / STUDENT，机构管理员别名 TENANT_ADMIN、
 * INSTITUTION_ADMIN 统一归一到 ADMIN），每个功能点分「可查看 read / 可操作 write」两档；
 * 没有配置记录时用默认值（多数功能默认全开，生成同类题与修改批改内容默认关闭）。
 * 系统管理员（platform admin）不受机构侧限制，并可配置其他角色的权限。
 * 注意：本类只管「功能是否开放」，不做行级数据过滤，租户隔离仍需业务查询自带 tenant_id 条件。
 */
@Service
@RequiredArgsConstructor
public class FeaturePermissions {
    private static final Set<String> ROLES = Set.of("ADMIN", "TEACHER", "STUDENT");
    private static final AntPathMatcher PATHS = new AntPathMatcher();
    private final JdbcTemplate db;
    private final BillingService billing;
    private final com.ai.learning.modules.billing.PackageUsage packageUsage;
    private final StudentAccess studentAccess;

    /**
     * 可授权的功能点枚举：label 为后台展示名，pages 为前端路由（用于算出隐藏/只读菜单），
     * patterns 为需要该权限的接口路径（Ant 风格，供拦截器匹配）。
     */
    public enum Feature {
        PAYROLL("工资管理", "/teacher/salary", "/api/course/schedule/payroll/**"),
        COURSE_RECORD("上课记录", "/course/record", "/api/course/schedule/history /api/course/schedule/records"),
        COURSE_MINE("我的课表", "/course/mine", "/api/course/schedule/mine/**"),
        SCHEDULE("课程计划与排课", "/edu/plan /course/schedule", "/api/course/schedule/**"),
        LESSON("课堂记录与请假", "/edu/class-record", "/api/class-record/**"),
        CLASSES("班级课程", "/edu/class /student/class /report/class", "/api/student/class/** /api/practice/assignments/report"),
        STUDENTS("学生管理", "/student/list", "/api/student/**"),
        TEACHERS("教师管理", "/teacher/list", "/api/teacher/**"),
        WEEKLY("学情报告与学习计划", "/report/student /report/student-detail /report/mine /report/parent",
                "/api/practice/learning-report /api/practice/weekly-study/**"),
        REVIEW("复习任务", "/review", "/api/practice/review/**"),
        MISTAKES("错题集", "/mistake", "/api/practice/mistakes /api/mistake/**"),
        UPLOAD("试卷上传", "/exam/upload", "/api/practice/upload"),
        SIMILAR_EXERCISE("生成同类题（学生角色授权）", "", "/api/practice/similar/**"),
        QUESTION_BANK("教师收藏题库与分配练习", "/exam/question-bank", "/api/practice/question-bank/**"),
        CLASS_PAPERS("班级试卷与练习", "/exam/assembly /exam/class-papers", "/api/practice/assignments/** /api/practice/assembly/**"),
        MANUAL_GRADING("修改批改内容", "", "/api/practice/*/manual-grading/**"),
        GRADING("批改记录与原题", "/exam/record /exam/correct /exam/result",
                "/api/practice/**"),
        BILLING_REVIEW("充值审核与缴费记录", "/finance/record",
                "/api/billing/payments /api/billing/recharge/pending /api/billing/recharge/review-balance /api/billing/recharge/*/decision"),
        INSTITUTION_PROFILE("机构基本信息", "/settings/info", "/api/institution/profile"),
        COOPERATION("机构合作", "/finance/cooperation", "/api/billing/cooperation/**"),
        BILLING_CONFIG("收费设置", "/finance/fee", "/api/billing/**"),
        MEMBERS("成员会员概览", "/finance/members", "/api/billing/members"),
        DASHBOARD("控制台", "/dashboard", "/api/dashboard/**"),
        KNOWLEDGE("知识点查询", "/knowledge", "/api/knowledge/**"),
        NOTICES("公告发布", "", "/api/notices");

        final String label;
        final List<String> pages;
        final List<String> patterns;

        Feature(String label, String pages, String patterns) {
            this.label = label;
            this.pages = pages.isBlank() ? List.of() : List.of(pages.split(" "));
            this.patterns = List.of(patterns.split(" "));
        }
    }

    /**
     * 单个功能点的读写权限；read=false 表示菜单隐藏，read=true 且 write=false 表示只读。
     */
    public record Rule(boolean read, boolean write) {}
    /**
     * 平台侧修改某个功能点权限的入参；read 与 write 必须同时给出，且不允许「不可看但可操作」。
     */
    public record Update(Feature feature, Boolean read, Boolean write) {}
    /**
     * 权限配置列表项：功能点 + 展示名 + 涉及页面 + 当前规则，用于平台权限设置页。
     */
    public record Item(Feature feature, String label, List<String> pages, Rule rule) {}
    /**
     * 当前登录用户的有效权限视图，前端据此渲染菜单与按钮：
     * hiddenPages 需隐藏、readOnlyPages 需置灰；packageRequiredFeatures 表示套餐额度已用完、
     * 需要引导购买的功能；studentAccessEnabled 表示学生端总开关是否开放。
     */
    public record Effective(String role, List<String> hiddenPages, List<String> readOnlyPages, boolean publishNotices, boolean similarExercise, boolean similarExerciseVisible, List<String> packageRequiredFeatures, boolean studentAccessEnabled) {}

    private static final Rule DEFAULT = new Rule(true, true);
    private static final Rule NOT_GRANTED = new Rule(false, false);

    private static Rule defaultRule(Feature feature) {
        return (feature == Feature.SIMILAR_EXERCISE || feature == Feature.MANUAL_GRADING) ? NOT_GRANTED : DEFAULT;
    }

    /** 会员收费相关的配置、审批与合作结算只归平台，机构管理员即使有角色记录也不生效。 */
    private static final java.util.Set<Feature> PLATFORM_ONLY =
            java.util.EnumSet.of(Feature.BILLING_CONFIG, Feature.BILLING_REVIEW, Feature.COOPERATION);

    private boolean similarExerciseAllowed(String role, Rule grading, Rule grant) {
        if (!"STUDENT".equals(role) || !grading.write() || !grant.read()) return false;
        long student = billing.currentUser();
        Boolean configured = packageUsage.featureEnabled(student, role,
                com.ai.learning.modules.billing.PackageBenefits.Feature.SIMILAR);
        return configured != null ? configured
                : grant.write() || billing.hasPurchasedStudentAccess(student, TenantContext.getTenantId());
    }

    /**
     * 当前登录用户的有效权限：先按角色取配置，再按平台/机构身份裁剪掉仅平台可用的功能，
     * 最后换算成前端需要的隐藏页面、只读页面与开关位。
     *
     * <p>「生成同类题」还要叠加学生是否已购权益的判定；学生/教师还会带上本套餐中额度已耗尽的功能列表。
     * 只读查询，不修改配置。
     */
    public Effective current() {
        String role = role(TenantContext.getTenantName());
        var rules = rules(role);
        if (!TenantContext.isPlatformAdmin()) PLATFORM_ONLY.forEach(feature -> rules.put(feature, NOT_GRANTED));
        var hidden = rules.entrySet().stream().filter(entry -> !entry.getValue().read())
                .flatMap(entry -> entry.getKey().pages.stream()).distinct().toList();
        var readOnly = rules.entrySet().stream().filter(entry -> entry.getValue().read() && !entry.getValue().write())
                .flatMap(entry -> entry.getKey().pages.stream()).distinct().toList();
        Rule grading = rules.getOrDefault(Feature.GRADING, DEFAULT);
        Rule similar = rules.getOrDefault(Feature.SIMILAR_EXERCISE, NOT_GRANTED);
        return new Effective(role, hidden, readOnly, rules.getOrDefault(Feature.NOTICES, DEFAULT).write(),
                similarExerciseAllowed(role, grading, similar),
                "STUDENT".equals(role) && grading.write() && similar.read(),
                java.util.Set.of("STUDENT", "TEACHER").contains(role)
                        ? packageUsage.balances(billing.currentUser(), role).stream()
                            .filter(balance -> balance.limit() == 0).map(balance -> balance.feature().name()).toList()
                        : List.of(),
                // 三级开关合并后的结果：学生需 A、C 同时开启，机构学生还需 B 开启
                studentAccess.allowed(billing.currentUser(), role, TenantContext.getTenantId()));
    }

    /**
     * 平台侧查看某角色的全部可配置功能点及当前权限。
     *
     * @param requestedRole 目标角色，可为别名（TENANT_ADMIN / INSTITUTION_ADMIN）
     * @throws BusinessException 非超级管理员，或角色不是三种可授权角色之一
     */
    public List<Item> list(String requestedRole) {
        requirePlatform();
        String role = manageableRole(requestedRole);
        var rules = rules(role);
        return java.util.Arrays.stream(Feature.values())
                .filter(feature -> supports(role, feature))
                .map(feature -> new Item(feature, feature.label, feature.pages, rules.getOrDefault(feature, defaultRule(feature))))
                .toList();
    }

    /**
     * 平台侧修改某角色某功能点的读写权限（按 role_code + feature_code upsert，幂等）。
     *
     * <p>会校验该功能点确实适用于该角色，且不接受「不可查看但可操作」的组合；
     * 修改只影响之后发起的请求，已登录用户刷新 /api/permissions/me 即可生效（无缓存）。
     *
     * @throws BusinessException 非超级管理员、角色非法、功能点不适用于该角色、读写组合非法
     */
    public void update(String requestedRole, Update change) {
        requirePlatform();
        String role = manageableRole(requestedRole);
        if (change.feature() == null || !supports(role, change.feature()) || change.read() == null || change.write() == null || (!change.read() && change.write()))
            throw new BusinessException("请设置有效的查看与操作权限");
        db.update("""
                INSERT INTO t_role_feature_permission (role_code,feature_code,can_read,can_write,updated_by)
                VALUES (?,?,?,?,?) ON DUPLICATE KEY UPDATE can_read=VALUES(can_read),can_write=VALUES(can_write),updated_by=VALUES(updated_by)
                """, role, change.feature().name(), change.read(), change.write(), billing.currentUser());
    }

    /**
     * 拦截器使用的判定方法：该角色能否访问某个接口路径。
     *
     * <p>未登录角色、未命中任何功能点、以及少数「登录即可访问」的路径（会员状态、公告浏览、
     * 收到的充值记录等）一律放行；GET/HEAD 视为读操作，其余方法视为写操作。
     * 修改批改内容、生成同类题还需额外条件（见 {@link #manualGradingAllowed} 与同类题权益判定）。
     */
    public boolean allows(String authenticatedRole, String path, String method) {
        String role = role(authenticatedRole);
        if (!ROLES.contains(role)) return true;
        Feature feature = feature(path, method);
        if (feature == null) return true;
        if (feature == Feature.MANUAL_GRADING) return manualGradingAllowed(role);
        if (feature == Feature.SIMILAR_EXERCISE)
            return similarExerciseAllowed(role, rule(role, Feature.GRADING), rule(role, feature));
        Rule rule = rule(role, feature);
        return isRead(method) ? rule.read() : rule.write();
    }

    /**
     * 能否手工修改批改结果：只有管理员/教师，且同时拥有「批改记录」与「修改批改内容」两个写权限。
     * 学生永远为 false。
     */
    public boolean manualGradingAllowed(String authenticatedRole) {
        String role = role(authenticatedRole);
        return ("ADMIN".equals(role) || "TEACHER".equals(role))
                && rule(role, Feature.GRADING).write() && rule(role, Feature.MANUAL_GRADING).write();
    }

    private Rule rule(String role, Feature feature) {
        List<Rule> found = db.query("""
                SELECT can_read,can_write FROM t_role_feature_permission WHERE role_code=? AND feature_code=?
                """, (rs, n) -> new Rule(rs.getBoolean(1), rs.getBoolean(2)), role, feature.name());
        return found.isEmpty() ? defaultRule(feature) : found.get(0);
    }

    private Feature feature(String path, String method) {
        // Keep login recovery, membership status and the tenant/student's own checkout accessible.
        if (path.equals("/api/billing/me") || path.equals("/api/billing/members")
                || PATHS.match("/api/billing/recharge/mine/**", path)
                || PATHS.match("/api/notices/**", path) && !("POST".equals(method) && path.equals("/api/notices"))
                || path.equals("/api/practice/managed-students") || path.equals("/api/practice/open-subjects")) return null;
        for (Feature feature : Feature.values())
            if (feature.patterns.stream().anyMatch(pattern -> PATHS.match(pattern, path))) return feature;
        return null;
    }

    private boolean isRead(String method) {
        return "GET".equals(method) || "HEAD".equals(method);
    }

    private Map<Feature, Rule> rules(String role) {
        Map<Feature, Rule> result = new EnumMap<>(Feature.class);
        if (!ROLES.contains(role)) return result;
        db.query("SELECT feature_code,can_read,can_write FROM t_role_feature_permission WHERE role_code=?",
                rs -> { result.put(Feature.valueOf(rs.getString(1)), new Rule(rs.getBoolean(2),rs.getBoolean(3))); }, role);
        return result;
    }

    private boolean supports(String role, Feature feature) {
        return switch (feature) {
            case PAYROLL, TEACHERS, BILLING_REVIEW, COOPERATION, INSTITUTION_PROFILE, BILLING_CONFIG, MEMBERS, NOTICES -> "ADMIN".equals(role);
            case STUDENTS, COURSE_RECORD, SCHEDULE, CLASSES, DASHBOARD -> !"STUDENT".equals(role);
            case MANUAL_GRADING -> !"STUDENT".equals(role);
            case QUESTION_BANK -> "TEACHER".equals(role);
            case CLASS_PAPERS -> !"ADMIN".equals(role);
            case REVIEW, SIMILAR_EXERCISE -> "STUDENT".equals(role);
            default -> true;
        };
    }

    private String manageableRole(String role) {
        String canonical = role(role);
        if (!ROLES.contains(canonical)) throw new BusinessException("请选择机构管理员、教师或学生角色");
        return canonical;
    }

    private String role(String value) {
        if (value == null) return "";
        return switch (value.toUpperCase(Locale.ROOT)) {
            case "TENANT_ADMIN", "INSTITUTION_ADMIN" -> "ADMIN";
            default -> value.toUpperCase(Locale.ROOT);
        };
    }

    private void requirePlatform() {
        if (!TenantContext.isPlatformAdmin()) throw new BusinessException("仅超级管理员可配置功能权限");
    }
}
