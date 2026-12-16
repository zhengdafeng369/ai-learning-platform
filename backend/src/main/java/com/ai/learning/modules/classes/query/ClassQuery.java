package com.ai.learning.modules.classes.query;

import com.ai.learning.framework.base.BaseQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 班级列表的查询条件，继承 {@link BaseQuery} 的分页参数。
 *
 * <p>字段基本与班级实体对齐，空值表示不参与筛选；{@code tenantId} 实际由
 * 框架上下文注入，前端传入不会越权查询其他机构。</p>
 */
@Data
@Schema(description = "班级信息表查询对象")
public class ClassQuery extends BaseQuery {


    /**
     * 班级ID
     */
    @Schema(description = "班级ID")
    private Long id;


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