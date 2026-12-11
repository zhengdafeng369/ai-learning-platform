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
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM t_question WHERE exam_activity_id = #{practiceId} AND deleted = 0 ORDER BY question_no")
    @Results(@Result(column = "cognitive_complexity", property = "cognitiveComplexity"))
    List<Question> selectForPractice(@Param("practiceId") Long practiceId);

    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT EXISTS(SELECT 1 FROM t_question_recognition_feedback f JOIN t_practice p ON p.id=f.practice_id AND p.rerun_question_id=f.question_id WHERE f.practice_id=#{practiceId} AND f.pending=TRUE)")
    boolean hasPendingRecognitionFeedback(@Param("practiceId") Long practiceId);

    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT crop_path FROM t_question WHERE exam_activity_id = #{practiceId} AND id = #{questionId} AND deleted = 0")
    String selectPracticeCrop(@Param("practiceId") Long practiceId, @Param("questionId") Long questionId);

    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT figure_paths FROM t_question WHERE exam_activity_id = #{practiceId} AND id = #{questionId} AND deleted = 0")
    String selectPracticeFigures(@Param("practiceId") Long practiceId, @Param("questionId") Long questionId);
}
