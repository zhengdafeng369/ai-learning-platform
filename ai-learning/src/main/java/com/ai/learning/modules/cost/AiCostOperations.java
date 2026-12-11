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

@Service
@RequiredArgsConstructor
@Slf4j
public class AiCostOperations {
    private static final String OPERATION = "aiCostOperation";
    private final JdbcTemplate db;
    private final PlatformTransactionManager transactions;
    private final ObjectMapper json;

    /** 费用独立入账，业务回滚或模型输出未通过校验时仍保留已发生的调用。 */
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

    public void generationSource(String source) {
        String operation = MDC.get(OPERATION);
        if (operation != null)
            write("记录生成来源 " + operation, () -> db.update(
                    "UPDATE t_ai_cost_operation SET generation_source=? WHERE id=?", source, operation));
    }

    public record AssemblySlot(int id, String source) {}

    /** 只保存题位编号和来源，预览题干和答案不写入成本日志。 */
    public void assemblySlots(List<AssemblySlot> slots) {
        String operation = MDC.get(OPERATION);
        if (operation != null)
            write("记录组卷题位来源 " + operation, () -> db.update(
                    "UPDATE t_ai_cost_operation SET assembly_slots=? WHERE id=?", json.valueToTree(slots).toString(), operation));
    }

    /** 组卷工作线程继承请求 MDC，从而让并行批次和重试归入同一次组卷。 */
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
