package com.ai.learning.modules.practice.dto;

import lombok.Data;
import javax.validation.constraints.NotNull;

/**
 * 触发批改的请求体：只携带练习 ID（字符串形式，避免前端 Long 精度丢失）与可选学生编码。
 *
 * <p>批改是幂等触发的：同一练习在已完成或处理中时重复提交不应重复调用外部识别服务，
 * 具体判重由调用方服务实现负责，本 DTO 不做校验。</p>
 */
@Data
public class MarkPracticeDTO {
    @NotNull(message = "练习ID不能为空")
    private String practiceId;

//    @NotNull(message = "学生编码不能为空")
    private String studentCode;
}