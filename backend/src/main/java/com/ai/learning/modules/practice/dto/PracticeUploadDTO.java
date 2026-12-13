package com.ai.learning.modules.practice.dto;

import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;
import java.time.LocalDateTime;
import org.springframework.web.multipart.MultipartFile;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotEmpty;
import java.util.List;

/**
 * 练习上传请求体
 */
@Data
public class PracticeUploadDTO {

    private Long assignmentId;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime examTime;

    @NotBlank(message = "练习标题不能为空")
    private String title;

    @NotBlank(message = "学科不能为空")
    private String subject;

    @NotEmpty(message = "试卷图片不能为空")
    private List<MultipartFile> paperFiles;

    private List<MultipartFile> answerFiles;   // 答题卡图片可选
}