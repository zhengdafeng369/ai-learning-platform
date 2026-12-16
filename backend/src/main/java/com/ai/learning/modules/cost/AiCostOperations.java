package com.ai.learning.modules.cost;

import cn.hutool.json.JSONObject;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * AI 成本记账：把一次 AI 任务及其内部每次模型调用写入成本表，供超管核算用量与费用。
 *
 * <p>核心约定：记账使用独立事务（PROPAGATION_REQUIRES_NEW），且记账异常被吞掉只记 error 日志。
 * 因此主业务回滚不会抹掉已真实发生的模型费用，记账失败也不会让业务请求失败。
 * 任务执行期间任务 ID 写入 MDC（key = {@code aiCostOperation}），期间的所有模型调用自动归到同一任务。</p>
 *
 * <p>不记录题干、答案与提示词正文，只记题位编号与来源，避免成本日志变成内容库。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AiCostOperations {
    /** MDC 中保存当前任务 ID 的 key。 */
    private static final String OPERATION = "aiCostOperation";
    private final JdbcTemplate db;
    private final PlatformTransactionManager transactions;
    private final ObjectMapper json;

    /**
     * 包住一次 AI 任务：先登记任务记录，再执行，最后按执行结果回写状态。
     * <p>
     * 状态含义：COMPLETED 正常完成、PARTIAL 部分成功（由 incomplete 判定）、FAILED 抛异常。
     * 记账使用独立事务（REQUIRES_NEW）且吞掉记账异常，所以主业务回滚不会连带删除已发生的调用成本，
     * 也不会因为记账失败而让业务报错——日志里会留下「AI 成本记账失败」用于兜底排查。
     * 执行期间把任务 ID 写入 MDC，任务内所有模型调用自动归到同一任务下。
     *
     * @param kind       任务类型
     * @param actor      发起人用户 ID
     * @param tenant     所属机构 ID
     * @param reference  业务单据 ID
     * @param title      任务标题，超长会被截断到 255 字符
     * @param work       实际业务动作
     * @param incomplete 判定业务结果是否只算部分完成
     * @param <T>        业务返回类型
     * @return 业务动作的返回值
     */
    public <T> T record(String kind, long actor, Long tenant, String reference, String title,
                        Supplier<T> work, Predicate<T> incomplete) {
        String id = UUID.randomUUID().toString();
        String previous = MDC.get(OPERATION);
        write("登记任务 " + id, () -> db.update("""
                INSERT INTO t_ai_cost_operation(id,kind,actor_id,tenant_id,reference_id,title) VALUES(?,?,?,?,?,?)
                """, id, kind, actor, tenant, reference, title.substring(0, Math.min(title.length(), 255))));
        MDC.put(OPERATION, id);
        String status = "FAILED";
        try {
            T result = work.get();
            status = incomplete.test(result) ? "PARTIAL" : "COMPLETED";
            return result;
        } finally {
            if (previous == null) MDC.remove(OPERATION);
            else MDC.put(OPERATION, previous);
            String finalStatus = status;
            write("更新任务 " + id, () -> db.update("UPDATE t_ai_cost_operation SET status=? WHERE id=?", finalStatus, id));
        }
    }

    /**
     * 记录本次任务的生成来源（如 AI 生成、题库复用），只在任务上下文中生效。
     *
     * @param source 来源标识
     */
    public void generationSource(String source) {
        String operation = MDC.get(OPERATION);
        if (operation != null)
            write("记录生成来源 " + operation, () -> db.update(
                    "UPDATE t_ai_cost_operation SET generation_source=? WHERE id=?", source, operation));
    }

    public record AssemblySlot(int id, String source) {}

    /**
     * 记录组卷每个题位的来源（AI 生成 / 题库复用等）。
     *
     * <p>只保存题位编号和来源，预览题干与答案不写入成本日志；组卷工作线程会继承请求 MDC，
     * 因此并行批次与重试都归入同一次组卷任务。</p>
     */
    public void assemblySlots(List<AssemblySlot> slots) {
        String operation = MDC.get(OPERATION);
        if (operation != null)
            write("记录组卷题位来源 " + operation, () -> db.update(
                    "UPDATE t_ai_cost_operation SET assembly_slots=? WHERE id=?", json.valueToTree(slots).toString(), operation));
    }

    /**
     * 记录一次模型（或 OCR 接口）调用的 token 用量。
     * <p>
     * 用量取自响应的 usage 字段，兼容 prompt_tokens/input_tokens 两种命名；
     * 拿不到用量或数值非法时按 null 入库，后续统计会归入未定价/未知用量而不是记成 0。
     * 不在任务上下文中时直接忽略。
     *
     * @param model    模型名，需与单价表一致
     * @param response 模型响应
     */
    public void call(String model, JSONObject response) {
        String operation = MDC.get(OPERATION);
        if (operation == null) return;
        Object raw = response == null ? null : response.get("usage");
        JSONObject usage = raw instanceof JSONObject value ? value : null;
        Long input = tokens(usage, "prompt_tokens", "input_tokens");
        Long output = tokens(usage, "completion_tokens", "output_tokens");
        write("登记模型调用 " + operation, () -> db.update("""
                INSERT INTO t_ai_cost_call(operation_id,model,input_tokens,output_tokens) VALUES(?,?,?,?)
                """, operation, model, input, output));
    }

    private static Long tokens(JSONObject usage, String field, String alternative) {
        if (usage == null) return null;
        Long value = usage.get(field) == null ? usage.getLong(alternative, null) : usage.getLong(field, null);
        return value != null && value >= 0 ? value : null;
    }

    private void write(String action, Runnable statement) {
        try {
            var tx = new TransactionTemplate(transactions);
            tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            tx.executeWithoutResult(status -> statement.run());
        } catch (RuntimeException error) {
            log.error("AI 成本记账失败 {}", action, error);
        }
    }
}
