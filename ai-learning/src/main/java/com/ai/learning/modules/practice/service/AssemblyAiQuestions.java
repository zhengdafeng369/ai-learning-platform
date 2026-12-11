package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.practice.SubjectRules;
import com.ai.learning.modules.auth.service.AuthLimits;
import com.ai.learning.modules.exam.service.AliApiClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
class AssemblyAiQuestions {
    private static final int BATCH_SIZE = 5;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(24));
    private final AliApiClient client;
    private final AuthLimits limits;
    private final ObjectMapper json;

    @Value("${similar-exercise.model:qwen-plus}")
    private String model;

    record Candidate(int id, String stem, String answer, String explanation, List<String> choices) {}

    Map<Integer, SimilarExerciseTemplates.Exercise> generate(String user, List<AssemblyPreview.Slot> slots, Set<String> excluded, String subject) {
        try {
            limits.check("assembly-ai-preview", user, 8, 60);
        } catch (AuthLimits.LimitExceeded exception) {
            log.info("组卷 AI 请求达到频率上限，待补 {} 题", slots.size());
            return Map.of();
        }
        var generated = new HashMap<Integer, SimilarExerciseTemplates.Exercise>();
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(4);
        fill(slots, excluded, generated, deadline, subject);
        var missing = slots.stream().filter(slot -> !generated.containsKey(slot.id())).toList();
        if (!missing.isEmpty() && !Thread.currentThread().isInterrupted() && System.nanoTime() < deadline) fill(missing, excluded, generated, deadline, subject);
        log.info("组卷 AI 兜底完成，待补 {} 题，已生成 {} 题", slots.size(), generated.size());
        return generated;
    }

    @PreDestroy
    void shutdown() {
        workers.shutdownNow();
    }

    private void fill(List<AssemblyPreview.Slot> slots, Set<String> excluded,
                      Map<Integer, SimilarExerciseTemplates.Exercise> generated, long deadline, String subject) {
        var batches = new ArrayList<CompletableFuture<Map<Integer, SimilarExerciseTemplates.Exercise>>>();
        var priorStems = Set.copyOf(excluded);
        var requestContext = MDC.getCopyOfContextMap();
        for (int offset = 0; offset < slots.size(); offset += BATCH_SIZE) {
            var batch = slots.subList(offset, Math.min(offset + BATCH_SIZE, slots.size()));
            try {
                batches.add(CompletableFuture.supplyAsync(() -> {
                    // SLF4J MDC 依赖线程本地存储，复用线程时显式传递并清理请求上下文。
                    if (requestContext != null) MDC.setContextMap(requestContext);
                    try {
                        return generateBatch(batch, priorStems, subject);
                    } finally {
                        MDC.clear();
                    }
                }, workers));
            } catch (java.util.concurrent.RejectedExecutionException exception) {
                log.warn("组卷 AI 队列繁忙，暂缓 {} 道题", slots.size() - offset);
                break;
            }
        }
        for (var batch : batches) {
            if (!batch.isDone() && System.nanoTime() >= deadline) {
                batch.cancel(false);
                continue;
            }
            try {
                batch.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)
                        .forEach((id, exercise) -> {
                            if (excluded.add(exercise.stem())) generated.put(id, exercise);
                        });
            } catch (java.util.concurrent.TimeoutException exception) {
                batch.cancel(false);
                log.warn("组卷 AI 预览等待超时，保留已完成题位");
            } catch (InterruptedException exception) {
                batches.forEach(task -> task.cancel(false));
                Thread.currentThread().interrupt();
                return;
            } catch (java.util.concurrent.ExecutionException exception) {
                log.warn("组卷 AI 批次执行失败，保留其他批次结果");
            }
        }
    }

    private Map<Integer, SimilarExerciseTemplates.Exercise> generateBatch(List<AssemblyPreview.Slot> slots,
                                                                         Set<String> excluded, String subject) {
        var generated = new HashMap<Integer, SimilarExerciseTemplates.Exercise>();
        try {
            String raw = client.chatText(model, SubjectRules.prompt(subject, "generation") + """
                    你是所选学科的命题教师。按输入题位逐题原创，遵守题型、难度、主考点和所有关联考点。
                    题干必须包含全部条件。几何题可用文字明确描述，禁止引用未提供的图。
                    输出 JSON 对象 {"questions":[{"id":1,"stem":"题干","answer":"答案","explanation":"解析","choices":[]}]}。
                    选择题恰好四个不同选项，不加字母前缀，answer 原样填写唯一正确的选项文本。
                    填空题及解答题 choices 为空。按专项要求核对材料、推理和答案。解析简明，尽量在 150 字以内。不能满足要求的题位省略。
                    """, json.writeValueAsString(Map.of("subject", subject, "slots", slots, "excludedStems", excluded)), 3000);
            var candidates = json.readTree(raw).path("questions");
            var byId = new HashMap<Integer, AssemblyPreview.Slot>();
            slots.forEach(slot -> byId.put(slot.id(), slot));
            if (!candidates.isArray()) return generated;
            for (var node : candidates) {
                Candidate candidate;
                try {
                    candidate = json.treeToValue(node, Candidate.class);
                } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
                    continue;
                }
                var slot = byId.get(candidate.id());
                if (slot == null || generated.containsKey(slot.id()) || !valid(candidate, slot)) continue;
                if (excluded.contains(candidate.stem().strip())) continue;
                generated.put(slot.id(), new SimilarExerciseTemplates.Exercise(candidate.stem().strip(), "",
                        candidate.answer(), candidate.explanation(), null, candidate.choices(), slot.type().equals("解答题")));
            }
        } catch (Exception exception) {
            var cause = exception.getCause() == null ? exception : exception.getCause();
            log.warn("组卷 AI 批次失败，题位 {}，异常类型 {}", slots.stream().map(AssemblyPreview.Slot::id).toList(),
                    cause.getClass().getSimpleName());
        }
        return generated;
    }

    private boolean valid(Candidate candidate, AssemblyPreview.Slot slot) {
        if (blank(candidate.stem(), 1800) || blank(candidate.answer(), 900) || blank(candidate.explanation(), 2500)
                || candidate.stem().matches("(?s).*(如图|见图|图中|下图|上图).*") || candidate.choices() == null) return false;
        var choices = candidate.choices();
        if (!slot.type().equals("选择题")) return choices.isEmpty();
        return choices.size() == 4 && choices.stream().noneMatch(choice -> blank(choice, 300))
                && choices.stream().map(String::strip).distinct().count() == 4
                && choices.contains(candidate.answer());
    }

    private boolean blank(String value, int maximum) {
        return value == null || value.isBlank() || value.length() > maximum;
    }
}
