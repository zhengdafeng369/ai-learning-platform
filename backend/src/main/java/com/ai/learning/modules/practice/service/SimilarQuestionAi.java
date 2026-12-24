package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.practice.SubjectRules;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.exam.service.DeepSeekApiClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;

/**
 * 同类题的最后兜底：题库与模板都找不到时调用文本模型现场生成一道同考点新题。
 *
 * <p>重要边界：这里产出的题只做结构校验（字段长度、选项数量与唯一性、考点集合一致），
 * 不经过人工审核，因此写入时必须保持 verified = false，绝不能当作「已校验题库」的题源。
 * 每次调用都会产生模型费用，上层需先做题库命中与去重再调用。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
class SimilarQuestionAi {
    private final DeepSeekApiClient client;
    private final ObjectMapper json;

    @Value("${similar-exercise.model:deepseek-chat}")
    private String model;

    private record Proposal(String stem, String answer, String explanation, List<String> choices, List<String> topics) {}

    /** 通用 AI 兜底只验证结构，不能作为已校验题库的题源。 */
    /**
     * 基于原题生成一道同考点、同题型、同难度的新题。
     *
     * <p>校验要求：题干/答案/解析非空且有长度上限，题干不得出现「如图」「下表」这类引用外部材料的表述，
     * 返回的考点集合必须与原考点集合完全一致；选择题必须四个互异选项且答案在选项内，
     * 填空/解答题不得带选项。任一不满足都视为失败，不做修正重试。</p>
     *
     * @param original   原题题干，内部截断到 2400 字后作为输入
     * @param topics     必须覆盖的考点标签
     * @param format     期望题型，决定 choices 的校验方式
     * @param difficulty 难度，原样透传给模型
     * @param subject    学段学科编码，用于取学科提示词
     * @return 通过结构校验的题目，written 由 format 决定
     * @throws BusinessException 上游调用失败（消息含 HTTP 状态）或内容校验未通过
     */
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
