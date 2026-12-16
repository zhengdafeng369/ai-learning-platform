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
 *
 * <p>用于 multipart/form-data 一次性提交试卷图与答题卡图：paperFiles 必填（至少一页），
 * answerFiles 可选。assignmentId 非空表示这次练习属于某个班级作业，后续会回写作业完成情况；
 * 文件本身不在此处落库，由 controller 交给上传处理器决定存储路径。</p>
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