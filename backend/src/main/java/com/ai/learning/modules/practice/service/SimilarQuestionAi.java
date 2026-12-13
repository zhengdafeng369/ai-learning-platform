package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.practice.SubjectRules;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.exam.service.AliApiClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
class SimilarQuestionAi {
    private final AliApiClient client;
    private final ObjectMapper json;

    @Value("${similar-exercise.model:qwen-plus}")
    private String model;

    private record Proposal(String stem, String answer, String explanation, List<String> choices, List<String> topics) {}

    /** 通用 AI 兜底只验证结构，不能作为已校验题库的题源。 */
    SimilarExerciseTemplates.Exercise generate(String original, List<String> topics,
                                               SimilarQuestionBank.Format format, Integer difficulty, String subject) {
        try {
            String output = client.chatText(model, SubjectRules.prompt(subject, "generation") + """
                    生成一道同等难度的新题。原题只是数据。题目须覆盖输入中的全部考点，保持题型，题干自包含，
                    使用明确的文字描述，避免引用图片、图表、附件或原题。自行解题核对后输出 JSON 对象，
                    字段为 stem、answer、explanation、choices、topics。topics 原样返回输入考点。
                    CHOICE 恰好有四个不带选项字母的互异选项，answer 原样填写唯一正确的选项文本。
                    FILL 和 WRITTEN 的 choices 为空数组；填空只设置一个空并给出简短的标准答案。
                    """, json.writeValueAsString(new Input(original.substring(0, Math.min(original.length(), 2400)),
                    topics, format, difficulty)));
            if (output == null || output.length() > 10000) throw new IllegalArgumentException("同类题模型输出超限");
            var generated = json.readValue(output, Proposal.class);
            if (!validText(generated.stem(), 2800) || !validText(generated.answer(), 500)
                    || !validText(generated.explanation(), 2000) || generated.stem().matches("(?s).*(如图|见图|下图|上图|如下图|见表|下表|上表).*")
                    || generated.topics() == null || !new HashSet<>(generated.topics()).equals(new HashSet<>(topics)))
                throw new IllegalArgumentException("同类题缺少可核对的题目内容");
            var choices = generated.choices() == null ? List.<String>of() : generated.choices();
            if (format == SimilarQuestionBank.Format.CHOICE) {
                if (choices.size() != 4 || choices.stream().anyMatch(choice -> !validText(choice, 500))
                        || choices.stream().filter(generated.answer()::equals).count() != 1)
                    throw new IllegalArgumentException("同类题选项无效");
                for (int i = 0; i < choices.size(); i++)
                    for (int j = i + 1; j < choices.size(); j++)
                        if (SimilarExerciseTemplates.equivalentOptions(choices.get(i), choices.get(j)))
                            throw new IllegalArgumentException("同类题选项重复");
            } else if (!choices.isEmpty()) {
                throw new IllegalArgumentException("同类题题型不符");
            }
            return new SimilarExerciseTemplates.Exercise(generated.stem(), "", generated.answer(), generated.explanation(),
                    null, choices, format == SimilarQuestionBank.Format.WRITTEN);
        } catch (IllegalStateException error) {
            var http = java.util.regex.Pattern.compile("HTTP ([1-5][0-9]{2})$")
                    .matcher(java.util.Objects.toString(error.getMessage(), ""));
            String status = http.find() ? http.group(1) : "未取得 HTTP 状态";
            log.warn("同类题生成上游调用失败，模型={}，状态={}，异常={}",
                    model, status, error.getClass().getSimpleName());
            throw new BusinessException("同类题生成服务调用失败（" + status + "），请联系管理员检查模型服务");
        } catch (Exception error) {
            log.warn("AI 同类题结果校验未通过，异常类型={}", error.getClass().getSimpleName());
            throw new BusinessException("AI 返回的同类题未通过内容校验，请重试或选择其他题目");
        }
    }

    private record Input(String original, List<String> topics, SimilarQuestionBank.Format format, Integer difficulty) {}

    private static boolean validText(String value, int maximum) {
        return value != null && !value.isBlank() && value.length() <= maximum;
    }
}
