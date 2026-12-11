package com.ai.learning.modules.practice.dto;

import lombok.Data;
import javax.validation.constraints.NotNull;

@Data
public class MarkPracticeDTO {
    @NotNull(message = "练习ID不能为空")
    private String practiceId;

//    @NotNull(message = "学生编码不能为空")
    private String studentCode;
}