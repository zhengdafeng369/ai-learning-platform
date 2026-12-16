package com.ai.learning.modules.practice.query;

import com.ai.learning.framework.base.BaseQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 练习列表查询入参，分页与排序继承 BaseQuery，其余字段按等值条件过滤。
 *
 * <p>查询始终叠加租户与 deleted = 0 条件；按学生筛选用 studentCode（学生维度）或 userId（上传者维度），
 * 两者不能互相替代，混用会导致越权或漏查。</p>
 */
@Data
@Schema(description = "用户练习表，存储用户上传的试卷和答题卡信息查询对象")
public class PracticeQuery extends BaseQuery {


    /**
     * 练习ID，主键
     */
    @Schema(description = "练习ID，主键")
    private Long id;


    /**
     * 上传用户ID（关联 t_user 表）
     */
    @Schema(description = "上传用户ID（关联 t_user 表）")
    private Long userId;


    /**
     * 练习标题，例如：高一数学期末模拟
     */
    @Schema(description = "练习标题，例如：高一数学期末模拟")
    private String title;


    /**
     * 学科代码，例如：math、chinese、english、physics、chemistry、biology
     */
    @Schema(description = "学科代码，例如：math、chinese、english、physics、chemistry、biology")
    private String subject;


    /**
     * 试卷图片路径，多张图片用分号（;）分隔，例如：/uploads/practice/paper/abc.jpg;/uploads/practice/paper/def.jpg
     */
    @Schema(description = "试卷图片路径，多张图片用分号（;）分隔，例如：/uploads/practice/paper/abc.jpg;/uploads/practice/paper/def.jpg")
    private String paperFilePaths;


    /**
     * 答题卡图片路径，多张图片用分号（;）分隔
     */
    @Schema(description = "答题卡图片路径，多张图片用分号（;）分隔")
    private String answerFilePaths;


    /**
     * 批改状态：0-待处理，1-处理中，2-已完成，3-失败
     */
    @Schema(description = "批改状态：0-待处理，1-处理中，2-已完成，3-失败")
    private Byte status;


    /**
     * 创建时间
     */
    @Schema(description = "创建时间")
    private LocalDateTime createTime;


    /**
     * 批改完成时间
     */
    @Schema(description = "批改完成时间")
    private LocalDateTime finishTime;


}