package com.ai.learning.modules.teacherStudent.entity;

import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;
import com.ai.learning.framework.base.BaseEntity;

/**
 * 老师与学生关系表
 *
 * @author ph
 * @since 2026-05-12
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_teacher_student")
@Schema(description = "老师与学生关系表")
public class TeacherStudent extends BaseEntity {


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
     * 学生用户ID
     */
    @Schema(description = "学生用户ID")
    private Long studentCode;


    /**
     * 所属机构ID
     */
    @Schema(description = "所属机构ID")
    private Long orgCode;


    /**
     * 所属班级ID
     */
    @Schema(description = "所属班级ID")
    private Long classCode;


    /**
     * 教学科目编码：CHINESE = 语文、 MATH = 数学、ENGLISH = 英语、PHYSICS = 物理、CHEMISTRY = 化学
     */
    @Schema(description = "教学科目编码：CHINESE = 语文、 MATH = 数学、ENGLISH = 英语、PHYSICS = 物理、CHEMISTRY = 化学")
    private String subjectCode;


    /**
     * 关系类型： 1、主讲老师 2、辅导老师 3、班主任 4、助教 5、代课老师
     */
    @Schema(description = "关系类型： 1、主讲老师 2、辅导老师 3、班主任 4、助教 5、代课老师")
    private Byte relationType;


    /**
     * 开始教学时间
     */
    @Schema(description = "开始教学时间")
    private LocalDateTime startTime;


    /**
     * 结束教学时间
     */
    @Schema(description = "结束教学时间")
    private LocalDateTime endTime;


    /**
     *  状态： 0、已结束 1、正常 
     */
    @Schema(description = " 状态： 0、已结束 1、正常 ")
    private Byte bindStatus;


    /**
     * 累计授课次数
     */
    @Schema(description = "累计授课次数")
    private Integer lessonCount;


    /**
     * 累计授课时长(分钟)
     */
    @Schema(description = "累计授课时长(分钟)")
    private Integer totalDuration;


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
     * 创建时间
     */
    @Schema(description = "创建时间")
    private LocalDateTime createTime;


    /**
     * 更新人ID
     */
    @Schema(description = "更新人ID")
    private Long updateBy;


    /**
     * 更新时间
     */
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;


}