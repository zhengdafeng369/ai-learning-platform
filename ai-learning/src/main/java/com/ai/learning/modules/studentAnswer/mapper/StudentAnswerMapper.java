package com.ai.learning.modules.studentAnswer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.studentAnswer.entity.StudentAnswer;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import java.util.List;

/**
 * 学生每道题的答题明细，记录对错、得分和错误原因 Mapper
 *
 * @author ph
 * @since 2026-05-17
 */
@Mapper
public interface StudentAnswerMapper extends BaseMapper<StudentAnswer> {

    // 练习归属由调用方校验，明细表沿用练习 ID 关联。
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM t_student_answer WHERE exam_activity_id = #{practiceId} AND student_code = #{studentCode}")
    List<StudentAnswer> selectForPractice(@Param("practiceId") Long practiceId, @Param("studentCode") String studentCode);
}