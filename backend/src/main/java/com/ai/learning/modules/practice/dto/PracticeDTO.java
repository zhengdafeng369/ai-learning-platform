package com.ai.learning.modules.practice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 练习新增/编辑入参。
 *
 * <p>图片路径字段（paperFilePaths/answerFilePaths）是多图以分号拼接的字符串，不是文件本身，
 * 真正的上传走 multipart 接口（PracticeUploadDTO）。status 只允许新建时留空由服务端置 0，
 * 前端直接改状态会破坏批改进度的一致性，禁止通过本 DTO 推进状态机。</p>
 */
@Data
@Schema(description = "用户练习表，存储用户上传的试卷和答题卡信息DTO")
public class PracticeDTO {


    /**
     * 上传用户ID（关联 t_user 表）
     */
    @Schema(description = "上传用户ID（关联 t_user 表）")
    private Long userId;


    private String studentCode;

    /**
     * 练习标题，例如：高一数学期末模拟
     */
    @Schema(description = "练习标题，例如：高一数学期末模拟")
    private String title;


    /**
     * 学科代码，例如：math、chinese、english、physics、chemistry、biology
     */
    @Schema(description = "学科代码，例如：math、chinese、english、physics、chemistry、biology")
    private String subject;


    /**
     * 试卷图片路径，多张图片用分号（;）分隔，例如：/uploads/practice/paper/abc.jpg;/uploads/practice/paper/def.jpg
     */
    @Schema(description = "试卷图片路径，多张图片用分号（;）分隔，例如：/uploads/practice/paper/abc.jpg;/uploads/practice/paper/def.jpg")
    private String paperFilePaths;


    /**
     * 答题卡图片路径，多张图片用分号（;）分隔
     */
    @Schema(description = "答题卡图片路径，多张图片用分号（;）分隔")
    private String answerFilePaths;


    /**
     * 批改状态：0-待处理，1-处理中，2-已完成，3-失败
     */
    @Schema(description = "批改状态：0-待处理，1-处理中，2-已完成，3-失败")
    private Byte status;


    /**
     * 批改完成时间
     */
    @Schema(description = "批改完成时间")
    private LocalDateTime finishTime;


}