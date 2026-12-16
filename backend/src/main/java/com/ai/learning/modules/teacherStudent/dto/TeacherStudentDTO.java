package com.ai.learning.modules.teacherStudent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 教师与学生关系（t_teacher_student）的传输对象。
 *
 * <p>同一对师生在不同科目或班级下可以是多条记录；{@code subjectCode} 为 GENERAL
 * 且 {@code classCode} 为空时表示机构内的通用直接绑定，这也是当前分配功能使用的形态。</p>
 *
 * <p>关系结束用 {@code bindStatus = 0} 加 {@code endTime} 表达，保留历史以便统计课时。</p>
 */
@Data
@Schema(description = "老师与学生关系表DTO")
public class TeacherStudentDTO {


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
     * 更新人ID
     */
    @Schema(description = "更新人ID")
    private Long updateBy;


}