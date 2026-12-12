package com.ai.learning.modules.practice.controller;

import com.ai.learning.modules.practice.assignment.ClassPaperAssignments;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.ai.learning.modules.practice.SubjectRules;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.ai.learning.framework.util.FileStorageService;
import com.ai.learning.framework.util.PageUtils;
import com.ai.learning.modules.examResult.vo.ExamResultVO;
import com.ai.learning.modules.practice.dto.MarkPracticeDTO;
import com.ai.learning.modules.practice.dto.PracticeUploadDTO;
import com.ai.learning.modules.practice.entity.Practice;
import com.ai.learning.modules.practice.entity.PracticeImage;
import com.ai.learning.modules.practice.service.PracticeService;
import com.ai.learning.modules.practice.service.PracticeAccess;
import com.ai.learning.modules.practice.service.ManualGrading;
import com.ai.learning.modules.practice.service.LearningHistory;
import com.ai.learning.modules.practice.service.PracticeOperations;
import com.ai.learning.modules.practice.vo.PracticeVO;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.service.UserService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import com.ai.learning.framework.util.UploadImage;
import org.springframework.web.multipart.MultipartFile;

import javax.validation.Valid;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api/practice")
@RequiredArgsConstructor
public class PracticeController {

    private final PracticeService practiceService;
    private final ClassPaperAssignments classPapers;
    private final com.ai.learning.modules.permissions.FeaturePermissions featurePermissions;
    private final PracticeAccess access;
    private final ManualGrading manualGrading;
    private final PracticeOperations operations;
    private final com.ai.learning.modules.practice.service.SimilarWrittenReview writtenReview;
    private final LearningHistory history;
    private final com.ai.learning.modules.practice.service.WeeklyStudyReport weeklyStudy;
    private final com.ai.learning.modules.practice.service.WeeklyLearningPlan weeklyPlan;
    private final FileStorageService fileStorageService;
    private final com.ai.learning.modules.tenant.service.InstitutionCapacity capacity;
    private final UserService userService;

    @Value("${practice.crop-root:${PRACTICE_CROP_ROOT:${user.home}/PycharmProjects/aiLearn/outputs/crops}}")
    private String cropRoot;

    /**
     * 保存试卷与可选答题卡并登记批改任务。上传入口只返回练习编号，
     * OCR 扫描器异步领取作业，日志可按练习编号贯通两个服务。
     */
    private final com.ai.learning.modules.billing.PackageUsage packageUsage;

    private final com.ai.learning.modules.practice.SubjectAvailability subjects;

    @GetMapping("/open-subjects")
    public Result<java.util.List<String>> openSubjects() {
        return Result.success(subjects.enabled());
    }

    @PostMapping("/upload")
    @Transactional(rollbackFor = Exception.class)
    public Result<String> uploadPractice(@Valid @ModelAttribute PracticeUploadDTO dto,
                                         javax.servlet.http.HttpServletRequest request) throws IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Long userId = (Long) authentication.getPrincipal();
        User user = userService.getById(userId);
        if (user == null) {
            log.error("[练习上传] 用户不存在，用户ID: {}", userId);
            throw new RuntimeException("用户不存在");
        }
        var examTime = dto.getExamTime();
        if (examTime != null && examTime.isAfter(java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")))) {
            throw new com.ai.learning.framework.exception.BusinessException("考试时间不能晚于当前时间");
        }
        Long assignmentId = dto.getAssignmentId();
        if (assignmentId != null && !featurePermissions.allows(
                "STUDENT", "/api/practice/assignments/" + assignmentId + "/submit", "POST")) {
            throw new com.ai.learning.framework.exception.BusinessException("当前账号没有交卷权限");
        }
        // 批次全部通过格式、尺寸与解码校验，再保存任何一页或预占额度。
        dto.getPaperFiles().forEach(UploadImage::validatePaper);
        if (dto.getAnswerFiles() != null) dto.getAnswerFiles().forEach(UploadImage::validatePaper);
        Long institution = user.getUserType() != null && user.getUserType().startsWith("INDEPENDENT")
                ? null : user.getTenantId();
        long bytes = dto.getPaperFiles().stream().mapToLong(MultipartFile::getSize).sum();
        if (dto.getAnswerFiles() != null) bytes += dto.getAnswerFiles().stream().mapToLong(MultipartFile::getSize).sum();
        // 与重跑保持一致，先锁机构容量，再锁已有练习和交卷记录。
        capacity.requireUploadStorage(institution, bytes);
        Long previousAssignmentPracticeId = null;
        if (assignmentId != null) {
            var heading = classPapers.lockForUpload(assignmentId);
            previousAssignmentPracticeId = heading.previousPracticeId();
            dto.setTitle(heading.title());
            dto.setSubject(heading.subject());
        }
        dto.setSubject(SubjectRules.schoolSubject(dto.getSubject()));
        subjects.requireOpen(dto.getSubject());
        String date = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString().replace('-', '/');
        String batchDir = "practice/tenant-" + java.util.Objects.toString(user.getTenantId(), "independent")
                + "/" + date + "/user-" + userId + "/" + java.util.UUID.randomUUID();
        List<String> saved = new ArrayList<>();

        log.info("练习上传开始，actorId={}", userId);

        try {
            capacity.reserveAiRequest(institution);
            String quota = packageUsage.reserveGrading(userId, user.getRole());
            List<PracticeImage> paperImages = buildImageList(dto.getPaperFiles(), batchDir + "/paper", 1, saved);
            List<PracticeImage> answerImages = buildImageList(dto.getAnswerFiles(), batchDir + "/answer", 2, saved);

            Long practiceId = practiceService.createPracticeWithImages(
                    userId,
                    dto.getTitle(),
                    dto.getSubject(),
                    userId.toString(),
                    paperImages,
                    answerImages
            );
            operations.recordExamTime(practiceId, examTime);
            operations.recordUploadOrigin(practiceId, request);
            packageUsage.attachGrading(quota, practiceId);
            if (assignmentId != null) classPapers.markSubmitted(assignmentId, practiceId, previousAssignmentPracticeId);
            // 数据库提交失败时，移除已写入文件系统的上传件。
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) {
                        for (String path : saved) {
                            try {
                                fileStorageService.deleteStoredFile(path);
                            } catch (IOException error) {
                                log.warn("回滚练习上传文件失败，practiceId={}", practiceId, error);
                            }
                        }
                    }
                }
            });
            log.info("练习已登记，practiceId={}, actorId={}, paperPages={}, answerPages={}",
                    practiceId, userId, paperImages.size(), answerImages.size());
            return Result.success(practiceId.toString());
        } catch (Exception e) {
            // 文件系统不参与数据库事务，批次失败时清理已经写完的页。
            for (String path : saved) {
                try {
                    fileStorageService.deleteStoredFile(path);
                } catch (IOException cleanupError) {
                    e.addSuppressed(cleanupError);
                }
            }
            log.error("练习上传失败，actorId={}, savedPages={}", userId, saved.size(), e);
            throw e;
        }
    }

    private List<PracticeImage> buildImageList(List<MultipartFile> files, String subDir, int imageType, List<String> saved) throws IOException {
        if (files == null || files.isEmpty()) {
            return Collections.emptyList();
        }
        List<PracticeImage> list = new ArrayList<>();
        for (MultipartFile file : files) {
            String path = fileStorageService.saveFile(file, subDir);
            saved.add(path);
            PracticeImage img = new PracticeImage();
            img.setImageType(imageType);
            img.setFilePath(path);
            img.setFileName(file.getOriginalFilename());
            img.setFileSize(file.getSize());
            list.add(img);
        }
        return list;
    }

    private static final java.util.Set<String> PUBLIC_FAILURES = java.util.Set.of(
            "整卷作答无法可靠判定，请检查原图后补传或重新批改",
            "DeepSeek 和千问网页版均未能完成作答补读，所有题目待核。请查看详情。",
            "千问兜底被百炼拒绝（Arrearage）。请恢复百炼账户的 API 服务后重跑；已保存的批改结果会保留。",
            "阿里云 OCR 服务已过期，百炼视觉兜底也因账号欠费受限。请联系管理员恢复服务后，用原图重新批改。",
            "阿里云识别服务因账号欠费受限，请联系管理员恢复服务后重新批改",
            "识别服务拒绝了试卷识别请求，请联系管理员核对识别配置后重试",
            "识别服务授权不可用，请联系管理员恢复服务后重试",
            "识别服务暂时不可用，请稍后重新批改",
            "试卷图片无法读取，请重新上传清晰的 JPG 或 PNG",
            "未能识别出试题，请检查图片清晰度和页序后重试",
            "试卷识别失败，请检查图片后重新批改"
    );

    private static String visibleFailure(Practice practice) {
        if (!Byte.valueOf((byte) 3).equals(practice.getStatus())) return null;
        String reason = practice.getErrorMsg();
        // Keep worker stack traces and provider request data out of records returned to users.
        if (reason == null || reason.isBlank()) return "批改未完成。请联系管理员查看失败详情。";
        if (reason.startsWith("千问网页版浏览器未连接")
                || reason.startsWith("千问网页版没有可用的浏览器会话")
                || reason.startsWith("千问网页版自动化依赖未安装")) {
            return "千问网页版兜底无法连接浏览器。请联系管理员恢复千问浏览器连接后，使用原图重新批改。";
        }
        if (reason.startsWith("千问网页拒绝访问")) {
            return "千问网页版拒绝了兜底请求。请联系管理员检查登录状态后重试。";
        }
        if (reason.equals("备用作答识别服务不可用，所有题目待核。请查看详情，并联系管理员恢复识别服务。")) {
            return "DeepSeek 和千问网页版均未能完成作答补读，所有题目待核。请查看详情。";
        }
        if (reason.contains("OcrServiceExpired")) {
            return "试卷识别服务授权已到期。请联系管理员恢复服务后，使用原图重新批改。";
        }
        if (reason.startsWith("千问网页版未返回可核验 JSON") || reason.startsWith("千问网页版失败环节：读取")) {
            return "千问网页版兜底未返回可用题干。可先查看原图，再尝试重新批改。";
        }
        if (reason.equals("整卷作答无法可靠判定，请检查原图后补传或重新批改")) {
            return "已生成逐题结果，但本次没有可确认的对错结果。请打开详情查看待核题，再决定是否补传或重跑。";
        }
        return PUBLIC_FAILURES.contains(reason) ? reason : "批改未完成。请联系管理员查看失败详情。";
    }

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
                .lt(to != null, Practice::getCreateTime, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(Practice::getCreateTime, Practice::getId);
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
            vo.setErrorMsg(visibleFailure(practice));
            return vo;
        }));
    }

    @GetMapping("/managed-students")
    public Result<List<PracticeAccess.Student>> managedStudents() {
        return Result.success(access.managedStudents(access.current()));
    }

    @GetMapping("/learning-report")
    public Result<LearningHistory.Report> learningReport(@RequestParam(required = false) Long studentId) {
        var account = access.current();
        Long target = studentId == null ? account.user() : studentId;
        if (!access.canReadStudent(account, target)) return Result.fail("无权查看该学生");
        return Result.success(history.report(access.studentTenant(account, target), target));
    }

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

    @GetMapping("/review/progress")
    public Result<java.util.Map<String, java.util.List<com.ai.learning.modules.practice.service.PracticeReview.StudyAttempt>>> studyProgress() {
        return Result.success(review.studyProgress(access.current()));
    }

    @PostMapping("/review/progress")
    public Result<com.ai.learning.modules.practice.service.PracticeReview.StudyAttempt> saveStudyProgress(
            @RequestBody com.ai.learning.modules.practice.service.PracticeReview.StudyCheck check) {
        return Result.success(review.saveStudyAttempt(access.current(), check));
    }

    @GetMapping("/review")
    public Result<com.ai.learning.modules.practice.service.PracticeReview.Tasks> reviewTasks(
            @RequestParam(defaultValue = "due") String status,
            @RequestParam(defaultValue = "1") int page) {
        return Result.success(review.list(access.current(), status, page));
    }

    @PostMapping("/review/{practiceId}/{questionId}")
    public Result<Void> submitReview(@PathVariable long practiceId, @PathVariable long questionId,
            @RequestBody com.ai.learning.modules.practice.service.PracticeReview.Check check) {
        review.submit(access.current(), practiceId, questionId, check);
        return Result.success();
    }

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

    @GetMapping("/result/{practiceId}")
    public Result<ExamResultVO> getResult(@PathVariable Long practiceId) {
        Practice practice = practiceService.getById(practiceId);
        if (!access.canRead(access.current(), practice)) {
            return Result.fail("无权查看该练习");
        }

        ExamResultVO result = practiceService.getResultDetail(practiceId);
        if (result != null) {
            if (result.getQuestions() != null && !result.getQuestions().isEmpty()) {
                var originals = operations.originalDisplayContent(practiceId);
                var manual = operations.manuallyEditedQuestionIds(practiceId);
                result.getQuestions().forEach(question -> question.setOriginalDisplayContent(
                        manual.contains(question.getQuestionId()) ? question.getContent() : originals.get(question.getQuestionId())));
            }
            var actor = access.current();
            if (actor.platform()) {
                result.setOnlineReference(operations.onlineReferences(java.util.List.of(practiceId)).get(practiceId));
            }
            var source = writtenReview.source(practiceId);
            result.setSimilarSource(source);
            result.setManageable(source == null && access.canManage(actor, practice));
            result.setCanManualGrade(source == null && manualGrading.canGrade(actor, practice));
            result.setRerunFailed(Byte.valueOf((byte) 3).equals(practice.getStatus()));
            // 所有用户都能看到失败原因（不只是平台管理员）
            result.setGradingFailure(visibleFailure(practice));
            if ((actor.platform() || actor.institutionAdmin()) && result.getQuestions() != null) {
                var diagnostics = operations.ocrDiagnostics(practiceId);
                result.getQuestions().forEach(question -> question.setOcrDiagnostic(diagnostics.get(question.getQuestionId())));
            }
            if (actor.platform()) {
                if (result.getQuestions() != null && result.getQuestions().stream().anyMatch(question ->
                        "ungraded".equals(question.getGradeStatus()) || "未作答".equals(question.getErrorReason())
                                || "未识别到完整有效作答".equals(question.getErrorReason()))) {
                    var events = operations.referenceSearchEvents(practiceId);
                    String referenceIssue = result.getOnlineReference() != null && result.getOnlineReference().found()
                            ? "已核验网上原卷，但没有从该来源补到本题标准答案。"
                            : events.contains("web:disabled") ? "公开原卷检索未启用。"
                            : events.contains("web_search:not_configured") ? "全网搜索未配置，未取得本题的同版参考答案。"
                            : events.isEmpty() ? "没有保存原卷检索诊断。"
                            : events.stream().anyMatch(event -> event.contains(":http_")) ? "公开来源请求失败，未取得本题的同版参考答案。"
                            : "未取得可核验的同版参考答案。";
                    result.getQuestions().forEach(question ->
                            question.setGradingIssues(PracticeOperations.gradingIssues(question, referenceIssue)));
                }
            }
            if (source == null && access.canManage(actor, practice) && result.getQuestions() != null) {
                var feedback = new java.util.HashMap<String, PracticeOperations.RecognitionFeedback>();
                operations.recognitionFeedback(practiceId).forEach(item -> feedback.put(Long.toString(item.questionId()), item));
                for (var question : result.getQuestions()) {
                    var item = feedback.get(question.getQuestionId());
                    if (item == null) continue;
                    question.setRecognitionAvailable(true);
                    question.setRecognitionVersion(item.version());
                    question.setRecognitionAttempts(item.attempts());
                    question.setRecognitionPending(item.pending());
                    question.setRecognitionOutcome(item.outcome());
                }
            }
        }
        return Result.success(result);
    }

    @GetMapping("/{practiceId}/questions/{questionId}/crop")
    public ResponseEntity<Resource> getQuestionCrop(@PathVariable Long practiceId, @PathVariable Long questionId,
            @RequestParam(required = false) Integer figureIndex) {
        Practice practice = practiceService.getById(practiceId);
        if (!access.canRead(access.current(), practice)
                || practice.getFinishTime() == null || (!Byte.valueOf((byte) 2).equals(practice.getStatus()) && !Byte.valueOf((byte) 3).equals(practice.getStatus()))) {
            return ResponseEntity.notFound().build();
        }

        String cropPath = figureIndex == null ? practiceService.getQuestionCropPath(practiceId, questionId)
                : practiceService.getQuestionFigurePath(practiceId, questionId, figureIndex);
        if (cropPath == null || cropPath.isBlank()) {
            return ResponseEntity.notFound().build();
        }

        try {
            Path configuredRoot = Path.of(cropRoot).toAbsolutePath().normalize();
            Path root = configuredRoot.toRealPath();
            Path stored = Path.of(cropPath).normalize();
            // OCR 的相对路径以批次目录和图片文件名结尾，Java 与 Python 的工作目录不同。
            if (!stored.isAbsolute() && stored.getNameCount() < 2) {
                return ResponseEntity.notFound().build();
            }
            Path prefix = stored.getParent() == null ? null : stored.getParent().getParent();
            if (!stored.isAbsolute() && prefix != null && !root.endsWith(prefix) && !configuredRoot.endsWith(prefix)) {
                return ResponseEntity.notFound().build();
            }
            Path image = (stored.isAbsolute() ? stored :
                    root.resolve(stored.subpath(stored.getNameCount() - 2, stored.getNameCount()))).toRealPath();
            if (!image.startsWith(root) || !Files.isRegularFile(image)) {
                return ResponseEntity.notFound().build();
            }
            String name = image.getFileName().toString().toLowerCase(Locale.ROOT);
            MediaType type;
            if (name.endsWith(".png")) {
                type = MediaType.IMAGE_PNG;
            } else if (name.endsWith(".jpg") || name.endsWith(".jpeg")) {
                type = MediaType.IMAGE_JPEG;
            } else {
                return ResponseEntity.notFound().build();
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(type)
                    .body(new UrlResource(image.toUri()));
        } catch (IOException | InvalidPathException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @GetMapping("/{practiceId}/original-images")
    public Result<List<ManualGrading.Page>> originalImages(@PathVariable long practiceId) {
        var actor = access.current();
        var pages = manualGrading.originalPages(actor, practiceId);
        log.info("查看批改原图列表，practiceId={}, actorId={}, pages={}", practiceId, actor.user(), pages.size());
        return Result.success(pages);
    }

    @GetMapping("/{practiceId}/original-images/{imageId}")
    public ResponseEntity<Resource> originalImage(@PathVariable long practiceId, @PathVariable long imageId) {
        var actor = access.current();
        var response = fileStorageService.originalImage(manualGrading.originalPagePath(actor, practiceId, imageId));
        log.info("读取批改原图，practiceId={}, imageId={}, actorId={}, status={}",
                practiceId, imageId, actor.user(), response.getStatusCode().value());
        return response;
    }

    @GetMapping("/{practiceId}/manual-grading/pages")
    public Result<List<ManualGrading.Page>> gradingPages(@PathVariable long practiceId) {
        return Result.success(manualGrading.pages(access.current(), practiceId));
    }

    @GetMapping("/{practiceId}/manual-grading/pages/{imageId}")
    public ResponseEntity<Resource> gradingPage(@PathVariable long practiceId, @PathVariable long imageId) {
        String path = manualGrading.pagePath(access.current(), practiceId, imageId);
        return fileStorageService.originalImage(path);
    }

    @PostMapping("/{practiceId}/manual-grading/{questionId}")
    public Result<ManualGrading.Totals> submitManualGrade(@PathVariable long practiceId, @PathVariable long questionId,
            @RequestBody ManualGrading.Submission submission) {
        return Result.success(manualGrading.submit(access.current(), practiceId, questionId, submission));
    }

    public record RerunRequest(Long questionId) {}

    @PostMapping("/{id}/rerun")
    public Result<Void> rerun(@PathVariable Long id, @RequestBody(required = false) RerunRequest request) {
        Long questionId = request == null ? null : request.questionId();
        var account = access.current();
        boolean accepted = operations.enqueue(id, questionId, account);
        log.info("批改重跑请求，practiceId={}, questionId={}, actorId={}, accepted={}",
                id, questionId, account.user(), accepted);
        return accepted ? Result.success() : Result.fail("无权重跑此练习，或练习尚未结束、单题切片不可用");
    }

    public record RecognitionFeedbackRequest(Integer version) {}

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

    @PostMapping("/{id}/cancel")
    public Result<Void> cancel(@PathVariable Long id) {
        var account = access.current();
        boolean cancelled = operations.cancel(id, account);
        log.info("停止批改请求，practiceId={}, actorId={}, cancelled={}", id, account.user(), cancelled);
        return cancelled ? Result.success() : Result.fail("无权停止，或任务不在批改中");
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        var account = access.current();
        boolean deleted = operations.delete(id, account);
        log.info("练习删除请求，practiceId={}, actorId={}, deleted={}", id, account.user(), deleted);
        return deleted ? Result.success() : Result.fail("无权删除此练习，或练习正在批改");
    }
}
