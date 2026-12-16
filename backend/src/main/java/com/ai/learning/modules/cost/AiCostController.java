package com.ai.learning.modules.cost;

import com.ai.learning.framework.response.Result;
import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * AI 成本查询与单价维护接口（{@code /api/saas/ai-cost}），限平台超级管理员访问。
 * <p>
 * 成本口径：大模型按「输入/输出 token × 每百万单价」折算，OCR 按「调用次数 × 单次单价」折算；
 * 未配置单价的调用会计入 {@code unpriced_calls} 而不是丢弃，便于发现漏配价格。
 * 列表接口每次最多返回 51 行（前端据是否满 51 行判断还有下一页），分页用 offset。
 * 明细只暴露 token 数、模型名与题位来源，不含题干与答案。
 */
@RestController
@RequestMapping("/api/saas/ai-cost")
@RequiredArgsConstructor
public class AiCostController {
    private static final String PRICE = """
            CAST(CASE WHEN c.ocr_units IS NOT NULL THEN r.per_call * c.ocr_units
                 WHEN r.model IS NOT NULL AND c.input_tokens IS NOT NULL AND c.output_tokens IS NOT NULL
                 THEN (c.input_tokens * r.input_per_million + c.output_tokens * r.output_per_million) / 1000000 END AS DECIMAL(28,12))
            """;
    private final JdbcTemplate db;

    /**
     * 按任务类型列出成本汇总。
     *
     * @param kind   任务类型：GRADING（练习批改）或 SIMILAR / ASSEMBLY / RECOGNITION
     * @param offset 偏移量，必须为非负数
     * @return 每个任务的调用次数、token 合计、预估费用与未定价调用数
     */
    @GetMapping
    public Result<List<Map<String, Object>>> tasks(@RequestParam(defaultValue = "GRADING") String kind,
                                                    @RequestParam(defaultValue = "0") int offset) {
        if (offset < 0) throw new BusinessException("分页参数无效");
        if ("GRADING".equals(kind)) {
            return Result.success(db.queryForList("""
                    SELECT p.id, p.reference_id, p.title, p.status, p.created_at,
                           g.same_paper,g.reused_questions,g.local_questions,g.ai_questions,
                           COUNT(c.id) call_count, COALESCE(SUM(c.input_tokens),0) input_tokens,
                           COALESCE(SUM(c.output_tokens),0) output_tokens,
                           SUM(%1$s) estimated_cost, COUNT(c.id)-COUNT(%1$s) unpriced_calls
                    FROM (
                        SELECT id AS practice_id, CAST(id AS CHAR) id, CAST(id AS CHAR) reference_id,
                               COALESCE(title,'未命名试卷') title,
                               CASE status WHEN 2 THEN 'COMPLETED' WHEN 3 THEN 'FAILED'
                                   WHEN 1 THEN 'RUNNING' ELSE 'PENDING' END status, create_time created_at
                        FROM t_practice ORDER BY create_time DESC,id DESC LIMIT 51 OFFSET ?
                    ) p
                    LEFT JOIN t_practice_grading_usage g ON g.practice_id=p.practice_id
                    LEFT JOIN (
                        SELECT id,practice_id,model,IF(total_tokens>0,prompt_tokens,NULL) input_tokens,
                               IF(total_tokens>0,completion_tokens,NULL) output_tokens, IF(stage='ocr_api',1,NULL) ocr_units
                        FROM t_token_usage
                    ) c ON c.practice_id=p.practice_id
                    LEFT JOIN t_ai_cost_rate r ON r.model=c.model COLLATE utf8mb4_bin
                    GROUP BY p.practice_id,p.id,p.reference_id,p.title,p.status,p.created_at,
                             g.same_paper,g.reused_questions,g.local_questions,g.ai_questions
                    ORDER BY p.created_at DESC,p.practice_id DESC
                    """.formatted(PRICE), offset));
        }
        if (!List.of("SIMILAR", "ASSEMBLY", "RECOGNITION").contains(kind))
            throw new BusinessException("未知任务类型");
        return Result.success(db.queryForList("""
                SELECT o.id, o.reference_id, o.title, o.status, o.created_at,o.generation_source,
                       COUNT(c.id) call_count, COALESCE(SUM(c.input_tokens),0) input_tokens,
                       COALESCE(SUM(c.output_tokens),0) output_tokens,
                       SUM(%1$s) estimated_cost, COUNT(c.id)-COUNT(%1$s) unpriced_calls
                FROM (SELECT * FROM t_ai_cost_operation WHERE kind=?
                      ORDER BY created_at DESC,id DESC LIMIT 51 OFFSET ?) o
                LEFT JOIN (SELECT id,operation_id,model,input_tokens,output_tokens,NULL ocr_units FROM t_ai_cost_call) c
                    ON c.operation_id=o.id
                LEFT JOIN t_ai_cost_rate r ON r.model=c.model COLLATE utf8mb4_bin
                GROUP BY o.id,o.reference_id,o.title,o.status,o.created_at,o.generation_source
                ORDER BY o.created_at DESC,o.id DESC
                """.formatted(PRICE), kind, offset));
    }

    /**
     * 查询单个任务的调用明细（最多 200 条），用于解释费用构成。
     *
     * @param kind 任务类型
     * @param id   任务 ID：批改传练习 ID，其它类型传操作 UUID
     * @return 每次调用的阶段、模型、token 与预估费用
     */
    @GetMapping("/calls")
    public Result<List<Map<String, Object>>> calls(@RequestParam String kind, @RequestParam String id) {
        if ("GRADING".equals(kind)) {
            return Result.success(db.queryForList("""
                    SELECT stage, model, IF(total_tokens>0,prompt_tokens,NULL) input_tokens,
                           IF(total_tokens>0,completion_tokens,NULL) output_tokens, IF(stage='ocr_api',1,NULL) ocr_units, create_time created_at
                    FROM t_token_usage WHERE practice_id=? ORDER BY id DESC LIMIT 200
                    """, Long.parseLong(id)));
        }
        UUID operation;
        try { operation = UUID.fromString(id); }
        catch (IllegalArgumentException error) { throw new BusinessException("任务编号无效"); }
        return Result.success(db.queryForList("""
                SELECT c.model,c.input_tokens,c.output_tokens,c.created_at,%s estimated_cost
                FROM (SELECT id,model,input_tokens,output_tokens,created_at,NULL ocr_units FROM t_ai_cost_call
                      WHERE operation_id=? ORDER BY id DESC LIMIT 200) c
                LEFT JOIN t_ai_cost_rate r ON r.model=c.model COLLATE utf8mb4_bin
                WHERE EXISTS (SELECT 1 FROM t_ai_cost_operation WHERE id=? AND kind=?)
                ORDER BY c.id DESC
                """.formatted(PRICE), operation.toString(), operation.toString(), kind));
    }

    /**
     * 查询某次组卷各题位的题目来源（本地题库 / 相似题 / AI 生成），用于核对成本与质量。
     *
     * @param id 组卷任务 ID
     * @return 题位编号与来源
     */
    @GetMapping("/assembly-slots")
    public Result<List<Map<String, Object>>> assemblySlots(@RequestParam UUID id) {
        return Result.success(db.queryForList("""
                SELECT slots.slot_id, slots.source
                FROM t_ai_cost_operation o
                JOIN JSON_TABLE(o.assembly_slots, '$[*]' COLUMNS (
                    slot_id INT PATH '$.id', source VARCHAR(12) PATH '$.source'
                )) slots
                WHERE o.id=? AND o.kind='ASSEMBLY'
                ORDER BY slots.slot_id
                """, id.toString()));
    }

    /**
     * 列出所有出现过的模型与 OCR 接口及其当前单价，未配置单价的记录单价为空。
     *
     * @return 单价列表
     */
    @GetMapping("/rates")
    public Result<List<Map<String, Object>>> rates() {
        return Result.success(db.queryForList("""
                SELECT m.model,r.input_per_million,r.output_per_million,r.per_call
                FROM (SELECT model FROM t_ai_cost_rate UNION SELECT model COLLATE utf8mb4_bin FROM t_ai_cost_call
                      UNION SELECT model COLLATE utf8mb4_bin FROM t_token_usage) m
                LEFT JOIN t_ai_cost_rate r ON r.model=m.model
                WHERE m.model<>'' ORDER BY m.model
                """));
    }

    public record Rate(String model, BigDecimal inputPerMillion, BigDecimal outputPerMillion, BigDecimal perCall) {}

    /**
     * 保存单价，按模型名有则更新无则插入。
     * <p>
     * 模型名以 {@code ocr:} 开头时按「单次调用价」计，其它按「每百万 token 输入/输出价」计，
     * 两类不能混填；单价非负、最多六位小数且小于一亿，防止误填造成成本统计失真。
     *
     * @param rate 单价配置
     */
    @PutMapping("/rates")
    public Result<Void> saveRate(@RequestBody Rate rate) {
        if (rate.model() == null || rate.model().isBlank() || rate.model().length() > 128)
            throw new BusinessException("请输入有效的模型或 OCR 接口名称");
        String model = rate.model().strip();
        boolean ocr = model.startsWith("ocr:");
        if (ocr ? !valid(rate.perCall()) : (!valid(rate.inputPerMillion()) || !valid(rate.outputPerMillion())))
            throw new BusinessException("请输入模型名称及有效的人民币单价，最多六位小数");
        db.update("""
                INSERT INTO t_ai_cost_rate(model,input_per_million,output_per_million,per_call) VALUES(?,?,?,?)
                ON DUPLICATE KEY UPDATE input_per_million=VALUES(input_per_million),
                                        output_per_million=VALUES(output_per_million),per_call=VALUES(per_call)
                """, model, ocr ? null : rate.inputPerMillion(), ocr ? null : rate.outputPerMillion(), ocr ? rate.perCall() : null);
        return Result.success();
    }

    private static boolean valid(BigDecimal rate) {
        return rate != null && rate.signum() >= 0 && rate.stripTrailingZeros().scale() <= 6
                && rate.compareTo(new BigDecimal("100000000")) < 0;
    }
}
