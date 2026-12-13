package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.question.vo.QuestionVO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PracticeGradingDiagnosticsTest {
    @Test
    void reportsMissingStemAndUnreadAnswerOnAnItemCountedWrong() {
        var question = new QuestionVO();
        question.setGradeStatus("wrong");
        question.setErrorReason("未作答");
        question.setOcrDiagnostic("百度切题未可靠定位该题");
        var issues = PracticeOperations.gradingIssues(question, "全网搜索未配置");
        assertEquals(java.util.List.of("切题与题干识别", "学生作答识别", "原卷与答案补全"),
                issues.stream().map(PracticeOperations.GradingIssue::step).toList());
    }

    @Test
    void distinguishesModelFailureFromAnOrdinaryWrongAnswer() {
        var question = new QuestionVO();
        question.setGradeStatus("ungraded");
        question.setContent("已读取的题干");
        question.setCorrectAnswer("A");
        question.setErrorReason("DeepSeek 服务不可用或批改失败");
        assertEquals("批改接口与校验", PracticeOperations.gradingIssues(question, null).get(0).step());
        question.setGradeStatus("wrong");
        question.setErrorReason("所选选项与标准答案不同");
        assertTrue(PracticeOperations.gradingIssues(question, null).isEmpty());
    }
}
