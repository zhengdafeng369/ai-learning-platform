package com.ai.learning.modules.courseStudent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 课程学生关联（t_course_student）的传输对象，描述学生报名某门课程的关系。
 *
 * <p>课次级的出勤与请假由排课/上课记录维护，本对象只承载报名关系与费用信息。</p>
 */
@Data
@Schema(description = "课程学生关联表DTO")
public class CourseStudentDTO {


    /**
     * 课程ID
     */
    @Schema(description = "课程ID")
    private Long courseId;


    /**
     * 学生ID
     */
    @Schema(description = "学生ID")
    private Long studentId;


    /**
     * 机构ID
     */
    @Schema(description = "机构ID")
    private Long orgId;


    /**
     * 报名时间
     */
    @Schema(description = "报名时间")
    private LocalDateTime enrollTime;


    /**
     * 来源：1、正常报名，2、机构分配，3、AI推荐
     */
    @Schema(description = "来源：1、正常报名，2、机构分配，3、AI推荐")
    private Byte sourceType;


    /**
     * 缴费状态：0、未缴费，1、已缴费，2、已退款
     */
    @Schema(description = "缴费状态：0、未缴费，1、已缴费，2、已退款")
    private Byte payStatus;


    /**
     * 学习状态：1、学习中，2、已结课，3、已退课
     */
    @Schema(description = "学习状态：1、学习中，2、已结课，3、已退课")
    private Byte learningStatus;


    /**
     * 学习进度(%)
     */
    @Schema(description = "学习进度(%)")
    private BigDecimal progress;


    /**
     * 累计出勤次数
     */
    @Schema(description = "累计出勤次数")
    private Integer totalAttendCount;


    /**
     * 缺勤次数
     */
    @Schema(description = "缺勤次数")
    private Integer absentCount;


    /**
     * 请假次数
     */
    @Schema(description = "请假次数")
    private Integer leaveCount;


}