package com.ai.learning.modules.practice.controller;

import com.ai.learning.modules.examResult.vo.ExamResultVO;
import com.ai.learning.modules.practice.entity.Practice;
import com.ai.learning.modules.practice.service.ManualGrading;
import com.ai.learning.modules.practice.service.PracticeAccess;
import com.ai.learning.modules.practice.service.PracticeOperations;
import com.ai.learning.modules.practice.service.PracticeService;
import com.ai.learning.modules.practice.service.SimilarWrittenReview;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;

/** 练习详情组装：原图/手工批改/相似题/失败诊断等展示字段。 */
@Component
@RequiredArgsConstructor
class PracticeResultAssembler {

    private final PracticeService practiceService;
    private final PracticeAccess access;
    private final PracticeOperations operations;
    private final ManualGrading manualGrading;
    private final SimilarWrittenReview writtenReview;

    ExamResultVO assemble(Long practiceId, Practice practice) {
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
                result.setOnlineReference(operations.onlineReferences(List.of(practiceId)).get(practiceId));
            }
            var source = writtenReview.source(practiceId);
            result.setSimilarSource(source);
            result.setManageable(source == null && access.canManage(actor, practice));
            result.setCanManualGrade(source == null && manualGrading.canGrade(actor, practice));
            result.setRerunFailed(Byte.valueOf((byte) 3).equals(practice.getStatus()));
            // 所有用户都能看到失败原因（不只是平台管理员）
            result.setGradingFailure(PracticeFailureText.visible(practice));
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
                var feedback = new HashMap<String, PracticeOperations.RecognitionFeedback>();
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
        return result;
    }
}
