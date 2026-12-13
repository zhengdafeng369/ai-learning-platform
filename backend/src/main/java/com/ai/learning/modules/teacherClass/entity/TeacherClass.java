package com.ai.learning.modules.teacherClass.entity;

import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;
import com.ai.learning.framework.base.BaseEntity;

/**
 * 老师与班级关系表
 *
 * @author ph
 * @since 2026-05-12
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_teacher_class")
@Schema(description = "老师与班级关系表")
public class TeacherClass extends BaseEntity {


    /**
     * 主键ID
     */
    @Schema(description = "主键ID")
    private Long id;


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
     * 创建时间
     */
    @Schema(description = "创建时间")
    private LocalDateTime createTime;


    /**
     * 更新人code
     */
    @Schema(description = "更新人code")
    private Long updateBy;


    /**
     * 更新时间
     */
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;


}