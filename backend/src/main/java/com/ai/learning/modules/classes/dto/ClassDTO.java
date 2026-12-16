package com.ai.learning.modules.classes.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;

/**
 * 班级信息（t_class）的传输对象，主要用于列表与详情展示。
 *
 * <p>写操作请使用 {@link ClassCreateDTO}，它额外承载成员与排课规则；
 * 本对象中的 {@code tenantId} 由服务端按当前上下文赋值，前端传入不生效。</p>
 */
@Data
@Schema(description = "班级信息表DTO")
public class ClassDTO {


    /**
     * 班级名称
     */
    @Schema(description = "班级名称")
    private String className;


    /**
     * 班级编码
     */
    @Schema(description = "班级编码")
    private String classCode;


    /**
     * 所属机构ID
     */
    @Schema(description = "所属机构ID")
    private Long tenantId;


    /**
     * 年级编码：G1、一年级  G2、 二年级 ... C1、初一 C2、初二 H1、高一
     */
    @Schema(description = "年级编码：G1、一年级  G2、 二年级 ... C1、初一 C2、初二 H1、高一")
    private String gradeCode;


    /**
     * 班级类型：1、 普通班 2、VIP班 3、一对一 4、 直播班  5、 AI训练班
     */
    @Schema(description = "班级类型：1、 普通班 2、VIP班 3、一对一 4、 直播班  5、 AI训练班")
    private Byte classType;


    /**
     * 班主任用户ID
     */
    @Schema(description = "班主任用户ID")
    private Long headTeacherCode;


    /**
     * 助教老师ID
     */
    @Schema(description = "助教老师ID")
    private Long assistantTeacherCode;


    /**
     * 最大学生人数
     */
    @Schema(description = "最大学生人数")
    private Integer maxStudentCount;


    /**
     * 当前学生人数
     */
    @Schema(description = "当前学生人数")
    private Integer currentStudentCount;


    /**
     * 开班日期
     */
    @Schema(description = "开班日期")
    private LocalDate startDate;


    /**
     * 结课日期
     */
    @Schema(description = "结课日期")
    private LocalDate endDate;


    /**
     * 课程时间安排
     */
    @Schema(description = "课程时间安排")
    private String classSchedule;


    /**
     * 教室名称
     */
    @Schema(description = "教室名称")
    private String classroom;


    /**
     * 班级封面图
     */
    @Schema(description = "班级封面图")
    private String coverImage;


    /**
     * 班级介绍
     */
    @Schema(description = "班级介绍")
    private String description;


    /**
     * 班级状态： 0、已停用 1、正常 2、已结课
     */
    @Schema(description = "班级状态： 0、已停用 1、正常 2、已结课")
    private Byte status;


    /**
     * 备注信息
     */
    @Schema(description = "备注信息")
    private String remark;


    /**
     * 创建人ID
     */
    @Schema(description = "创建人ID")
    private Long createBy;


    /**
     * 更新人code
     */
    @Schema(description = "更新人code")
    private Long updateBy;


}