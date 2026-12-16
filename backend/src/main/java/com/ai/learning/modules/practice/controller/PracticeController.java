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
            vo.setErrorMsg(PracticeFailureText.visible(practice));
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
        return Result.success(results.assemble(practiceId, practice));
    }

    @GetMapping("/{practiceId}/questions/{questionId}/crop")
    public ResponseEntity<Resource> getQuestionCrop(@PathVariable Long practiceId, @PathVariable Long questionId,
            @RequestParam(required = false) Integer figureIndex) {
        return crops.crop(practiceId, questionId, figureIndex);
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
