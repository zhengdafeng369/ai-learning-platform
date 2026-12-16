package com.ai.learning.modules.teacherClass.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 教师与班级关系（t_teacher_class）的传输对象。
 *
 * <p>描述一名教师在某个班级中的角色（主讲/班主任/助教/代课）与任职状态；
 * 「退出班级」通过 {@code status} 置 0 并记录 {@code leaveTime} 表达，不物理删除。</p>
 */
@Data
@Schema(description = "老师与班级关系表DTO")
public class TeacherClassDTO {


    /**
     * 老师用户ID
     */
    @Schema(description = "老师用户ID")
    private Long teacherCode;


    /**
     * 班级ID
     */
    @Schema(description = "班级ID")
    private Long classCode;


    /**
     * 所属机构ID
     */
    @Schema(description = "所属机构ID")
    private Long orgCode;


    /**
     * 授课科目：CHINESE 语文, MATH 数学, ENGLISH 英语, PHYSICS 物理, CHEMISTRY 化学
     */
    @Schema(description = "授课科目：CHINESE 语文, MATH 数学, ENGLISH 英语, PHYSICS 物理, CHEMISTRY 化学")
    private String subjectCode;


    /**
     * 教师角色： 1、主讲老师, 2、班主任 ,3、助教,4、代课老师
     */
    @Schema(description = "教师角色： 1、主讲老师, 2、班主任 ,3、助教,4、代课老师")
    private Byte teacherRole;


    /**
     * 每周课时数
     */
    @Schema(description = "每周课时数")
    private BigDecimal weeklyHours;


    /**
     * 加入班级时间
     */
    @Schema(description = "加入班级时间")
    private LocalDateTime joinTime;


    /**
     * 离开班级时间
     */
    @Schema(description = "离开班级时间")
    private LocalDateTime leaveTime;


    /**
     * 状态：0 已退出 1 正常
     */
    @Schema(description = "状态：0 已退出 1 正常")
    private Byte status;


    /**
     * 备注信息
     */
    @Schema(description = "备注信息")
    private String remark;


    /**
     * 创建人code
     */
    @Schema(description = "创建人code")
    private Long createBy;


    /**
     * 更新人code
     */
    @Schema(description = "更新人code")
    private Long updateBy;


}