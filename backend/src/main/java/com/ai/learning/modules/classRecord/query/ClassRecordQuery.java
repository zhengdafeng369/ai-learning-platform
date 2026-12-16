package com.ai.learning.modules.classRecord.query;

import com.ai.learning.framework.base.BaseQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 上课记录的分页查询条件，继承 {@link BaseQuery} 的分页参数。
 *
 * <p>字段与 {@link com.ai.learning.modules.classRecord.dto.ClassRecordDTO} 对齐，
 * 空值表示不参与筛选；机构与数据范围仍由服务端上下文限定。</p>
 */
@Data
@Schema(description = "上课记录表查询对象")
public class ClassRecordQuery extends BaseQuery {


    /**
     * 上课记录ID
     */
    @Schema(description = "上课记录ID")
    private Long id;


    /**
     * 排课ID
     */
    @Schema(description = "排课ID")
    private Long scheduleId;


    /**
     * 课程ID
     */
    @Schema(description = "课程ID")
    private Long courseId;


    /**
     * 授课老师ID
     */
    @Schema(description = "授课老师ID")
    private Long teacherId;


    /**
     * 机构ID
     */
    @Schema(description = "机构ID")
    private Long orgId;


    /**
     * 实际上课时间
     */
    @Schema(description = "实际上课时间")
    private LocalDateTime actualStartTime;


    /**
     * 实际下课时间
     */
    @Schema(description = "实际下课时间")
    private LocalDateTime actualEndTime;


    /**
     * 实际课时(分钟)
     */
    @Schema(description = "实际课时(分钟)")
    private Integer actualDuration;


    /**
     * 课堂总结
     */
    @Schema(description = "课堂总结")
    private String teachingSummary;


    /**
     * 教学进度
     */
    @Schema(description = "教学进度")
    private String teachingProgress;


    /**
     * 课堂重点
     */
    @Schema(description = "课堂重点")
    private String keyPoints;


    /**
     * 课堂难点
     */
    @Schema(description = "课堂难点")
    private String difficultPoints;


    /**
     * 课堂反馈
     */
    @Schema(description = "课堂反馈")
    private String classroomFeedback;


    /**
     * 布置作业
     */
    @Schema(description = "布置作业")
    private String homeworkAssigned;


    /**
     * 教师备注
     */
    @Schema(description = "教师备注")
    private String teacherRemark;


    /**
     * AI分析状态：0、未分析，1、已分析 
     */
    @Schema(description = "AI分析状态：0、未分析，1、已分析 ")
    private Byte aiAnalysisStatus;


    /**
     * 课堂录播地址
     */
    @Schema(description = "课堂录播地址")
    private String recordingUrl;


    /**
     * 课件附件
     */
    @Schema(description = "课件附件")
    private String attachmentUrl;


    /**
     * 创建时间
     */
    @Schema(description = "创建时间")
    private LocalDateTime createTime;


}