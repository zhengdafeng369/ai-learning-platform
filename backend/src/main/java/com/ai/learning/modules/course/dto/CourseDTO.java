package com.ai.learning.modules.course.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 课程主数据（t_course）的传输对象，课程列表与编辑表单共用。
 *
 * <p>字段既作入参也作出参，因此不在此处做必填校验，校验发生在 Service 层；
 * 与排课 {@link CourseScheduleDTO} 的区别是：本对象描述「课程品类」，
 * 不带具体上课时间，机构隔离由 Service 按当前租户写入 tenant_id。</p>
 */
@Data
@Schema(description = "课程信息表DTO")
public class CourseDTO {


    /**
     * 课程名称
     */
    @Schema(description = "课程名称")
    private String courseName;


    /**
     * 课程编码
     */
    @Schema(description = "课程编码")
    private String courseCode;


    /**
     * 所属机构ID
     */
    @Schema(description = "所属机构ID")
    private Long orgId;


    /**
     * 科目编码：CHINESE、语文，MATH、数学，ENGLISH、英语，PHYSICS、物理，CHEMISTRY、化学
     */
    @Schema(description = "科目编码：CHINESE、语文，MATH、数学，ENGLISH、英语，PHYSICS、物理，CHEMISTRY、化学")
    private String subjectCode;


    /**
     * 适用年级
     */
    @Schema(description = "适用年级")
    private String gradeCode;


    /**
     * 课程类型：1、小班课，2、一对一，3、直播课，4、录播课，5、AI课程
     */
    @Schema(description = "课程类型：1、小班课，2、一对一，3、直播课，4、录播课，5、AI课程")
    private Byte courseType;


    /**
     * 主讲老师ID
     */
    @Schema(description = "主讲老师ID")
    private Long teacherId;


    /**
     * 助教老师ID
     */
    @Schema(description = "助教老师ID")
    private Long assistantTeacherId;


    /**
     * 总课时
     */
    @Schema(description = "总课时")
    private BigDecimal totalHours;


    /**
     * 总课次数
     */
    @Schema(description = "总课次数")
    private Integer lessonCount;


    /**
     * 课程价格
     */
    @Schema(description = "课程价格")
    private BigDecimal price;


    /**
     * 最大学生数
     */
    @Schema(description = "最大学生数")
    private Integer maxStudentCount;


    /**
     * 当前学生数
     */
    @Schema(description = "当前学生数")
    private Integer currentStudentCount;


    /**
     * 开课日期
     */
    @Schema(description = "开课日期")
    private LocalDate startDate;


    /**
     * 结课日期
     */
    @Schema(description = "结课日期")
    private LocalDate endDate;


    /**
     * 课程封面
     */
    @Schema(description = "课程封面")
    private String coverImage;


    /**
     * 课程介绍
     */
    @Schema(description = "课程介绍")
    private String description;


    /**
     * 状态：0、已停用，1、招生中，2、进行中，3、已结课
     */
    @Schema(description = "状态：0、已停用，1、招生中，2、进行中，3、已结课")
    private Byte status;


    /**
     * 创建人
     */
    @Schema(description = "创建人")
    private Long createBy;


    /**
     * 更新人
     */
    @Schema(description = "更新人")
    private Long updateBy;


}