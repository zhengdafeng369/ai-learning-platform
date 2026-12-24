package com.ai.learning.modules.practice.controller;

import org.springframework.transaction.annotation.Transactional;
import com.ai.learning.modules.practice.SubjectRules;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.ai.learning.framework.util.FileStorageService;
import com.ai.learning.framework.util.PageUtils;
import com.ai.learning.modules.examResult.vo.ExamResultVO;
import com.ai.learning.modules.practice.dto.PracticeUploadDTO;
import com.ai.learning.modules.practice.entity.Practice;
import com.ai.learning.modules.practice.service.PracticeService;
import com.ai.learning.modules.practice.service.PracticeAccess;
import com.ai.learning.modules.practice.service.ManualGrading;
import com.ai.learning.modules.practice.service.LearningHistory;
import com.ai.learning.modules.practice.service.PracticeOperations;
import com.ai.learning.modules.practice.vo.PracticeVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import java.io.IOException;
import java.util.List;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;

/**
 * 练习主入口：上传、列表、结果、复习、错题、周报与批改控制的 HTTP 门面（路由前缀 /api/practice）。
 *
 * <p>职责边界：本类只做参数编排、权限校验与响应组装，业务规则在 PracticeAccess（数据可见范围）、
 * PracticeOperations（批改任务与重跑）、ManualGrading（人工批改）、MistakeReviewService（复习状态机）等服务中；
 * 文件读写分别委托给 PracticeUploadHandler（上传落盘）、PracticeCropFiles（切片读取）与 FileStorageService。</p>
 *
 * <p>权限模型：所有接口先取 {@code access.current()} 判断账号形态（平台 / 机构管理员 / 教师 / 学生），
 * 未通过 canReadStudent / canRead / canManage 校验时统一返回「无权…」而不是抛 4xx，
 * 新增接口必须沿用同样的校验，不能只依赖租户拦截器。租户条件在列表查询中显式拼装（平台可跨租户）。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/practice")
@RequiredArgsConstructor
public class PracticeController {

    private final PracticeService practiceService;
    private final PracticeAccess access;
    private final ManualGrading manualGrading;
    private final PracticeOperations operations;
    private final com.ai.learning.modules.practice.service.SimilarWrittenReview writtenReview;
    private final LearningHistory history;
    private final com.ai.learning.modules.practice.service.WeeklyStudyReport weeklyStudy;
    private final com.ai.learning.modules.practice.service.WeeklyLearningPlan weeklyPlan;
    private final FileStorageService fileStorageService;
    private final com.ai.learning.modules.practice.SubjectAvailability subjects;
    private final PracticeUploadHandler uploads;
    private final PracticeResultAssembler results;
    private final PracticeCropFiles crops;

    /**
     * 返回当前部署已开放的学科代码，前端据此渲染可选学科，避免展示无法批改的学科。
     */
    @GetMapping("/open-subjects")
    public Result<java.util.List<String>> openSubjects() {
        return Result.success(subjects.enabled());
    }

    /**
     * 保存试卷与可选答题卡并登记批改任务。上传入口只返回练习编号，
     * OCR 扫描器异步领取作业，日志可按练习编号贯通两个服务。
     */
    @PostMapping("/upload")
    @Transactional(rollbackFor = Exception.class)
    public Result<String> uploadPractice(@Valid @ModelAttribute PracticeUploadDTO dto,
                                         javax.servlet.http.HttpServletRequest request) throws IOException {
        return Result.success(uploads.upload(dto, request));
    }

    /**
     * 练习记录分页查询。
     *
     * <p>可见范围：平台账号不加租户条件；非平台账号限定自己的租户，租户为空时只匹配 tenant_id 为空的存量数据。
     * 学生/教师按 studentCode 集合过滤，同时兼容历史数据（user_id 对应存在 user_no 的学生行）。
     * pageSize 会被收敛到 1~100，pageNum 最小为 1；from/to 为自然日闭区间，to 内部加一天转成左闭右开。</p>
     *
     * @param studentId 目标学生，为空表示当前登录人；越权时返回失败而不是空列表
     * @param discipline 学科大类，经 SubjectRules 展开成学科代码集合
     * @param schoolStage 学段，同样展开成学科代码集合
     * @return 附加 studentName、manageable、similarWritten、onlineReference、脱敏后的 errorMsg 的分页结果；
     *         其中 onlineReference 只有平台账号才有值
     */
    @GetMapping("/records")
    public Result<PageResult<PracticeVO>> getRecords(
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "10") Integer pageSize,
            @RequestParam(required = false) Long recordId,
            @RequestParam(required = false) Long studentId,
            @RequestParam(required = false) String subject,
            @RequestParam(required = false) String discipline,
            @RequestParam(required = false) String schoolStage,
            @RequestParam(required = false) String title,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        var account = access.current();
        Long target = studentId == null ? account.user() : studentId;
        if (!access.canReadStudent(account, target)) return Result.fail("无权查看该学生");
        if (from != null && to != null && from.isAfter(to)) return Result.fail("开始日期不能晚于结束日期");
        Page<Practice> page = new Page<>(Math.max(1, pageNum), Math.max(1, Math.min(100, pageSize)));
        LambdaQueryWrapper<Practice> wrapper = new LambdaQueryWrapper<Practice>()
                .eq(!account.platform() && account.tenant() != null, Practice::getTenantId, account.tenant())
                .isNull(!account.platform() && account.tenant() == null, Practice::getTenantId)
                .and(studentId != null || !account.platform() && !account.institutionAdmin(), w ->
                        w.in(Practice::getStudentCode, access.recordStudentCodes(account, studentId)).or(legacy ->
                                legacy.eq(Practice::getUserId, target).apply("""
                                        EXISTS (SELECT 1 FROM t_user owner WHERE owner.id = t_practice.user_id
                                            AND owner.user_no = t_practice.student_code AND owner.deleted = 0)
                                        """)))
                .and(w -> w.eq(Practice::getDeleted, false).or().isNull(Practice::getDeleted))
                .eq(recordId != null, Practice::getId, recordId)
                .eq(subject != null && !subject.isBlank(), Practice::getSubject, subject)
                .like(title != null && !title.isBlank(), Practice::getTitle, title)
                .ge(from != null, Practice::getCreateTime, from == null ? null : from.atStartOfDay())
                .lt(to != null, Practice::getCreateTime, to == null ? null : to.plusDays(1).atStartOfDay());
        access.restrictAssignmentRead(wrapper, account);
        wrapper.orderByDesc(Practice::getCreateTime, Practice::getId);
        if (discipline != null && !discipline.isBlank())
            wrapper.in(Practice::getSubject, SubjectRules.subjectCodes(discipline));
        if (schoolStage != null && !schoolStage.isBlank())
            wrapper.in(Practice::getSubject, SubjectRules.stageSubjectCodes(schoolStage));
        var records = practiceService.page(page, wrapper);
        var studentNames = access.studentNames(records.getRecords());
        var writtenIds = writtenReview.generatedRecords(records.getRecords().stream().map(Practice::getId).toList());
        var onlineReferences = account.platform()
                ? operations.onlineReferences(records.getRecords().stream().map(Practice::getId).toList())
                : java.util.Map.<Long, PracticeOperations.OnlineReference>of();
        return Result.success(PageUtils.convert(records, practice -> {
            PracticeVO vo = new PracticeVO();
            BeanUtils.copyProperties(practice, vo);
            vo.setStudentName(studentNames.get(practice.getId()));
            vo.setManageable(access.canManage(account, practice));
            vo.setSimilarWritten(writtenIds.contains(practice.getId()));
            vo.setOnlineReference(onlineReferences.get(practice.getId()));
            vo.setErrorMsg(PracticeFailureText.visible(practice));
            return vo;
        }));
    }

    /**
     * 题号/题型匹配统计看板，仅平台管理员与机构管理员可查看。
     *
     * @param days 统计最近天数，默认 30，后端收敛到 1~365
     */
    @GetMapping("/matching-stats")
    public Result<PracticeOperations.MatchingStats> matchingStats(@RequestParam(defaultValue = "30") Integer days) {
        var account = access.current();
        if (!(account.platform() || account.institutionAdmin())) return Result.fail("无权查看匹配统计");
        return Result.success(operations.matchingStats(account.tenant(), account.platform(), days == null ? 30 : days));
    }

    /**
     * 当前账号可查看/管理的学生列表，用于学生切换下拉；结果由 PracticeAccess 按角色裁剪。
     */
    @GetMapping("/managed-students")
    public Result<List<PracticeAccess.Student>> managedStudents() {
        return Result.success(access.managedStudents(access.current()));
    }

    /**
     * 学习历史报告：按学生汇总历次练习的正确率与知识点走势。
     *
     * <p>studentId 为空表示本人；越权直接返回失败。租户取 access.studentTenant(...)，
     * 保证教师查看跨租户学生时仍按其真实租户统计。</p>
     */
    @GetMapping("/learning-report")
    public Result<LearningHistory.Report> learningReport(@RequestParam(required = false) Long studentId) {
        var account = access.current();
        Long target = studentId == null ? account.user() : studentId;
        if (!access.canReadStudent(account, target)) return Result.fail("无权查看该学生");
        return Result.success(history.report(access.studentTenant(account, target), target));
    }

    /**
     * 周学习报告（只读聚合，不落库）。
     *
     * @param week   目标周的任意一天，为空取本周
     * @param period 统计粒度，默认 week，其它取值由 WeeklyStudyReport 解释
     * @param subject 学科过滤，为空表示全科
     */
    @GetMapping("/weekly-study")
    public Result<com.ai.learning.modules.practice.service.WeeklyStudyReport.Report> weeklyStudy(
            @RequestParam(required = false) Long studentId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week,
            @RequestParam(required = false) String subject,
            @RequestParam(defaultValue = "week") String period) {
        var account = access.current();
        Long target = studentId == null ? account.user() : studentId;
        if (!access.canReadStudent(account, target)) return Result.fail("无权查看该学生");
        return Result.success(weeklyStudy.report(access.studentTenant(account, target), target, week, subject, period));
    }

    /**
     * 读取已保存的周学习计划（不触发生成，generate = false）。
     * 若该周尚无计划，返回的是按当前报告推导的只读视图，不会写库。
     */
    @GetMapping("/weekly-study/plan")
    public Result<com.ai.learning.modules.practice.service.WeeklyLearningPlan.Plan> readWeeklyPlan(
            @RequestParam(required = false) Long studentId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week,
            @RequestParam(required = false) String subject) {
        var account = access.current();
        Long target = studentId == null ? account.user() : studentId;
        if (!access.canReadStudent(account, target)) return Result.fail("无权查看该学生");
        Long tenant = access.studentTenant(account, target);
        return Result.success(weeklyPlan.plan(weeklyStudy.report(tenant, target, week, subject), tenant, false));
    }

    /**
     * 生成或重算周学习计划（generate = true），会调用外部模型并落库。
     *
     * <p>属于有成本的操作：不要在前端轮询里调用；重复调用会覆盖同一周的计划内容。</p>
     */
    @PostMapping("/weekly-study/plan")
    public Result<com.ai.learning.modules.practice.service.WeeklyLearningPlan.Plan> weeklyPlan(
            @RequestParam(required = false) Long studentId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week,
            @RequestParam(required = false) String subject) {
        var account = access.current();
        Long target = studentId == null ? account.user() : studentId;
        if (!access.canReadStudent(account, target)) return Result.fail("无权查看该学生");
        Long tenant = access.studentTenant(account, target);
        return Result.success(weeklyPlan.plan(weeklyStudy.report(tenant, target, week, subject), tenant, true));
    }

    private final com.ai.learning.modules.practice.service.PracticeReview review;

    /**
     * 取当前登录人的复习进度（练习巩固的作答尝试流水，按学生维度）。
     */
    @GetMapping("/review/progress")
    public Result<java.util.Map<String, java.util.List<com.ai.learning.modules.practice.service.PracticeReview.StudyAttempt>>> studyProgress() {
        return Result.success(review.studyProgress(access.current()));
    }

    /**
     * 记录一次复习/巩固的作答尝试（写库），供进度与错题状态联动。
     */
    @PostMapping("/review/progress")
    public Result<com.ai.learning.modules.practice.service.PracticeReview.StudyAttempt> saveStudyProgress(
            @RequestBody com.ai.learning.modules.practice.service.PracticeReview.StudyCheck check) {
        return Result.success(review.saveStudyAttempt(access.current(), check));
    }

    /**
     * 待复习任务列表。
     *
     * @param status 任务筛选，默认 due（到期未复习），其它取值由 PracticeReview 定义
     * @param page   页码，从 1 开始
     */
    @GetMapping("/review")
    public Result<com.ai.learning.modules.practice.service.PracticeReview.Tasks> reviewTasks(
            @RequestParam(defaultValue = "due") String status,
            @RequestParam(defaultValue = "1") int page) {
        return Result.success(review.list(access.current(), status, page));
    }

    /**
     * 提交一道题的重做结果，服务端据此推进该题的复习阶段。
     *
     * <p>副作用：写复习事件、可能更新错题状态；权限由 PracticeReview 内部按当前账号校验，
     * 不属于本人数据时抛业务异常。</p>
     */
    @PostMapping("/review/{practiceId}/{questionId}")
    public Result<Void> submitReview(@PathVariable long practiceId, @PathVariable long questionId,
            @RequestBody com.ai.learning.modules.practice.service.PracticeReview.Check check) {
        review.submit(access.current(), practiceId, questionId, check);
        return Result.success();
    }

    /**
     * 错题列表（派生数据 + 多条件筛选）。
     *
     * <p>三个视角：platformOverview（平台账号且未指定学生）跨租户统计全平台；
     * wholeInstitution（机构管理员且未指定学生）统计本机构；其余情况必须指定本人或有权查看的学生。
     * 前后两个日期同时存在且 from 晚于 to 时返回失败。</p>
     *
     * @param type 题型过滤，取值与题目表 type 一致
     * @param knowledgePoint 知识点名称过滤
     * @param practiceId/questionId 定位单题，用于从结果页跳回错题
     */
    @GetMapping("/mistakes")
    public Result<LearningHistory.Mistakes> mistakes(@RequestParam(required = false) Long studentId,
            @RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String discipline,
            @RequestParam(required = false) String title, @RequestParam(required = false) Integer type,
            @RequestParam(required = false) String knowledgePoint,
            @RequestParam(required = false) Long practiceId,
            @RequestParam(required = false) Long questionId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        var account = access.current();
        boolean platformOverview = studentId == null && account.platform();
        boolean wholeInstitution = studentId == null && account.institutionAdmin();
        Long target = platformOverview || wholeInstitution ? null : studentId == null ? account.user() : studentId;
        if (!platformOverview && !wholeInstitution && !access.canReadStudent(account, target)) return Result.fail("无权查看该学生");
        if (from != null && to != null && from.isAfter(to)) return Result.fail("开始日期不能晚于结束日期");
        var filters = new LearningHistory.MistakeFilters(title, type, knowledgePoint, from, to, practiceId, questionId,
                discipline == null || discipline.isBlank() ? java.util.List.of() : SubjectRules.subjectCodes(discipline));
        return Result.success(history.mistakes(platformOverview ? null : access.studentTenant(account, target), target, platformOverview,
                Math.max(1, pageNum), Math.max(1, Math.min(100, pageSize)), filters));
    }

    /**
     * 练习批改结果详情。
     *
     * <p>先按当前账号校验可读性（不存在或越权都返回「无权查看该练习」），再由 PracticeResultAssembler 补齐
     * 原题展示内容、人工修改标记、相似题来源、可批改/可重跑标记、脱敏失败原因；
     * OCR 诊断信息只对平台与机构管理员下发，识别反馈信息只对有管理权限的账号下发。</p>
     */
    @GetMapping("/result/{practiceId}")
    public Result<ExamResultVO> getResult(@PathVariable Long practiceId) {
        Practice practice = practiceService.getById(practiceId);
        if (!access.canRead(access.current(), practice)) {
            return Result.fail("无权查看该练习");
        }
        return Result.success(results.assemble(practiceId, practice));
    }

    /**
     * 读取单题切片图（或第 figureIndex 张配图）。
     *
     * @param figureIndex 为空时返回题目主切片，非空时返回对应配图
     * @return 图片流；无权访问、练习未结束（status 非 2/3）或文件缺失统一返回 404，不区分原因
     */
    @GetMapping("/{practiceId}/questions/{questionId}/crop")
    public ResponseEntity<Resource> getQuestionCrop(@PathVariable Long practiceId, @PathVariable Long questionId,
            @RequestParam(required = false) Integer figureIndex) {
        return crops.crop(practiceId, questionId, figureIndex);
    }

    /**
     * 列出手工批改可用的原图页（人工批改入口）。
     *
     * <p>需要人工批改权限，权限不足由 ManualGrading 抛业务异常；会记录访问日志以便审计。</p>
     */
    @GetMapping("/{practiceId}/original-images")
    public Result<List<ManualGrading.Page>> originalImages(@PathVariable long practiceId) {
        var actor = access.current();
        var pages = manualGrading.originalPages(actor, practiceId);
        log.info("查看批改原图列表，practiceId={}, actorId={}, pages={}", practiceId, actor.user(), pages.size());
        return Result.success(pages);
    }

    /**
     * 读取指定原图页的图片流；路径由 ManualGrading 校验归属后给出，未授权会抛业务异常。
     */
    @GetMapping("/{practiceId}/original-images/{imageId}")
    public ResponseEntity<Resource> originalImage(@PathVariable long practiceId, @PathVariable long imageId) {
        var actor = access.current();
        var response = fileStorageService.originalImage(manualGrading.originalPagePath(actor, practiceId, imageId));
        log.info("读取批改原图，practiceId={}, imageId={}, actorId={}, status={}",
                practiceId, imageId, actor.user(), response.getStatusCode().value());
        return response;
    }

    /**
     * 列出手工批改工作台的页列表（含每页可批改的题目），权限校验在 ManualGrading 内完成。
     */
    @GetMapping("/{practiceId}/manual-grading/pages")
    public Result<List<ManualGrading.Page>> gradingPages(@PathVariable long practiceId) {
        return Result.success(manualGrading.pages(access.current(), practiceId));
    }

    /**
     * 读取手工批改工作台指定页的图片流，路径经 ManualGrading 归属校验后返回。
     */
    @GetMapping("/{practiceId}/manual-grading/pages/{imageId}")
    public ResponseEntity<Resource> gradingPage(@PathVariable long practiceId, @PathVariable long imageId) {
        String path = manualGrading.pagePath(access.current(), practiceId, imageId);
        return fileStorageService.originalImage(path);
    }

    /**
     * 提交单题的人工批改结果（得分/判定可在请求体里逐字段覆盖）。
     *
     * <p>副作用：写库更新该题得分并重算整卷总分，返回累计结果；已生成相似题或超出可批改范围时
     * ManualGrading 会拒绝，前端应据此提示而不是重试。</p>
     */
    @PostMapping("/{practiceId}/manual-grading/{questionId}")
    public Result<ManualGrading.Totals> submitManualGrade(@PathVariable long practiceId, @PathVariable long questionId,
            @RequestBody ManualGrading.Submission submission) {
        return Result.success(manualGrading.submit(access.current(), practiceId, questionId, submission));
    }

    /** 重跑请求体：questionId 为空表示整卷重跑，非空表示只重跑该题（要求切片可用）。 */
    public record RerunRequest(Long questionId) {}

    /**
     * 触发批改重跑（入队异步执行，立即返回）。
     *
     * <p>幂等与限制由 PracticeOperations.enqueue 控制：无权限、练习尚未结束、单题切片不可用、
     * 或已有任务在排队时返回失败。重复提交不会产生第二条任务，但成功返回也不代表已开始批改，
     * 进度需通过 status 轮询或 WebSocket 获知。</p>
     */
    @PostMapping("/{id}/rerun")
    public Result<Void> rerun(@PathVariable Long id, @RequestBody(required = false) RerunRequest request) {
        Long questionId = request == null ? null : request.questionId();
        var account = access.current();
        boolean accepted = operations.enqueue(id, questionId, account);
        log.info("批改重跑请求，practiceId={}, questionId={}, actorId={}, accepted={}",
                id, questionId, account.user(), accepted);
        return accepted ? Result.success() : Result.fail("无权重跑此练习，或练习尚未结束、单题切片不可用");
    }

    /** 识别反馈请求体：version 必须是结果页当前展示的识别版本号。 */
    public record RecognitionFeedbackRequest(Integer version) {}

    /**
     * 对某一识别版本提交「识别有误」的反馈，触发重新识别。
     *
     * <p>需要同时具备读权限与管理权限。版本号小于 1、该版本已反馈过、正在处理中或已达反馈次数上限时返回失败，
     * 这些情况前端应刷新结果而不是重复提交（服务端按版本去重，重复调用不会重复消费算力）。</p>
     */
    @PostMapping("/{id}/question/{questionId}/recognition-feedback")
    public Result<Void> recognitionFeedback(@PathVariable long id, @PathVariable long questionId,
                                            @RequestBody RecognitionFeedbackRequest request) {
        var practice = practiceService.getById(id);
        var actor = access.current();
        if (practice == null || !access.canRead(actor, practice) || !access.canManage(actor, practice)) {
            return Result.fail("无权提交识别反馈");
        }
        if (request.version() == null || request.version() < 1
                || !operations.enqueueRecognitionFeedback(id, questionId, request.version())) {
            return Result.fail("该识别版本已提交反馈、正在处理或已达到反馈次数，请刷新结果");
        }
        return Result.success();
    }

    /**
     * 停止正在进行的批改任务（不删除练习与已产出结果）。
     * 无权限或任务不在批改中时返回失败。
     */
    @PostMapping("/{id}/cancel")
    public Result<Void> cancel(@PathVariable Long id) {
        var account = access.current();
        boolean cancelled = operations.cancel(id, account);
        log.info("停止批改请求，practiceId={}, actorId={}, cancelled={}", id, account.user(), cancelled);
        return cancelled ? Result.success() : Result.fail("无权停止，或任务不在批改中");
    }

    /**
     * 删除练习（逻辑删除，并清理关联图片/题目）。
     *
     * <p>批改中的练习不允许删除；无权限或状态不允许时返回失败。删除是不可逆的业务操作，
     * 前端需二次确认。</p>
     */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        var account = access.current();
        boolean deleted = operations.delete(id, account);
        log.info("练习删除请求，practiceId={}, actorId={}, deleted={}", id, account.user(), deleted);
        return deleted ? Result.success() : Result.fail("无权删除此练习，或练习正在批改");
    }
}
