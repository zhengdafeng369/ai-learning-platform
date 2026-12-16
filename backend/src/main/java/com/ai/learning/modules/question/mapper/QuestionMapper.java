package com.ai.learning.modules.question.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.question.entity.Question;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import java.util.List;

/**
 * 题目表，每个题目关联一个知识点（后续可扩展多知识点） Mapper
 *
 * @author ph
 * @since 2026-05-17
 */
@Mapper
public interface QuestionMapper extends BaseMapper<Question> {

    // 练习归属由调用方校验，明细表沿用练习 ID 关联。
    /**
     * 按练习 ID 取题目明细，按题号升序返回，供练习详情、批改与报告展示使用。
     *
     * <p>注意：{@code exam_activity_id} 在此处语义为练习 ID；注解关闭了租户拦截器（tenantLine），
     * 因此不会自动补 tenant_id 条件，调用方必须先确认该练习属于当前租户/当前用户，否则会造成越权读取。
     * 已过滤 deleted = 1 的记录；返回结果不做分页，题目量大时由调用方控制使用场景。</p>
     *
     * @param practiceId 练习 ID
     * @return 题目列表，无数据时为空列表
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM t_question WHERE exam_activity_id = #{practiceId} AND deleted = 0 ORDER BY question_no")
    @Results(@Result(column = "cognitive_complexity", property = "cognitiveComplexity"))
    List<Question> selectForPractice(@Param("practiceId") Long practiceId);

    /**
     * 判断该练习是否存在「待人工确认」的重新识别反馈（挂在 rerun_question_id 上且 pending = TRUE）。
     *
     * <p>用于阻止在识别结果未确认时继续出报告或重复触发重识别；同样绕过了租户拦截器，需调用方自行校验归属。</p>
     *
     * @param practiceId 练习 ID
     * @return true 表示仍有待确认反馈
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT EXISTS(SELECT 1 FROM t_question_recognition_feedback f JOIN t_practice p ON p.id=f.practice_id AND p.rerun_question_id=f.question_id WHERE f.practice_id=#{practiceId} AND f.pending=TRUE)")
    boolean hasPendingRecognitionFeedback(@Param("practiceId") Long practiceId);

    /**
     * 取单题的切片图路径，用于上传判题前的图片定位。
     *
     * @param practiceId 练习 ID（对应题目表的 exam_activity_id）
     * @param questionId 题目 ID
     * @return 相对路径；题目不属于该练习或已软删除时返回 null，调用方需按「图片缺失」处理
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT crop_path FROM t_question WHERE exam_activity_id = #{practiceId} AND id = #{questionId} AND deleted = 0")
    String selectPracticeCrop(@Param("practiceId") Long practiceId, @Param("questionId") Long questionId);

    /**
     * 取单题的配图路径串（可能为多图拼接），供批改页与报告渲染配图。
     *
     * @param practiceId 练习 ID（对应题目表的 exam_activity_id）
     * @param questionId 题目 ID
     * @return 配图路径串；无配图或记录不存在时返回 null
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT figure_paths FROM t_question WHERE exam_activity_id = #{practiceId} AND id = #{questionId} AND deleted = 0")
    String selectPracticeFigures(@Param("practiceId") Long practiceId, @Param("questionId") Long questionId);
}
