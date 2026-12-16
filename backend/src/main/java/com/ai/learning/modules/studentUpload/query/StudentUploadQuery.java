package com.ai.learning.modules.studentUpload.query;

import com.ai.learning.framework.base.BaseQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 答题卡上传记录的查询对象，字段与实体一致；尚无对应的列表接口，接入时需补租户与学生范围过滤。
 */
@Data
@Schema(description = "学生答题卡上传记录查询对象")
public class StudentUploadQuery extends BaseQuery {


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