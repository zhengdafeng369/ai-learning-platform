package com.ai.learning.modules.studentUpload.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import com.ai.learning.framework.base.BaseEntity;

/**
 * 学生答题卡上传记录
 *
 * <p>记录「某学生在某次考试活动上传了哪些图片」以及批改进度：status 0 待批改 / 1 批改中 / 2 已批改，
 * 失败原因写 errorLog 便于重试排查。图片本身不在库里，只存路径串（分号分隔）。
 * 继承 BaseEntity，带 tenant_id 与 deleted：进度与日志回写必须按机构与未删除条件更新，避免跨机构串数据。
 *
 * @author ph
 * @since 2026-05-17
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_student_upload")
@Schema(description = "学生答题卡上传记录")
public class StudentUpload extends BaseEntity {


    /**
     * 上传记录ID
     */
    @Schema(description = "上传记录ID")
    private Long id;


    /**
     * 考试活动ID
     */
    @Schema(description = "考试活动ID")
    private Long examActivityId;


    /**
     * 学生ID，关联用户表
     */
    @Schema(description = "学生ID，关联用户表")
    private Long studentId;


    /**
     * 答题卡图片路径，多个用分号分隔，如“/path/1.png;/path/2.png”
     */
    @Schema(description = "答题卡图片路径，多个用分号分隔，如“/path/1.png;/path/2.png”")
    private String answerFilePaths;


    /**
     * 上传时间
     */
    @Schema(description = "上传时间")
    private LocalDateTime uploadTime;


    /**
     * 批改状态：0-待批改，1-批改中，2-已批改
     */
    @Schema(description = "批改状态：0-待批改，1-批改中，2-已批改")
    private Byte status;


    /**
     * OCR或批改错误日志
     */
    @Schema(description = "OCR或批改错误日志")
    private String errorLog;


}