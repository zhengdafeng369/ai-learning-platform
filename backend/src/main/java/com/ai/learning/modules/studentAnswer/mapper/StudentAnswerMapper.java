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

    /**
     * 取某次练习（考试活动）下某个学生的全部答题明细。
     *
     * <p>故意忽略多租户拦截器（@InterceptorIgnore），因为批改流程里调用时可能尚未建立租户上下文；
     * 因此调用方必须先校验该练习归属，否则会读到别的机构的数据。本查询也不过滤 deleted。
     *
     * @param practiceId  练习/考试活动 ID，对应 exam_activity_id
     * @param studentCode 学生维度编码（不是用户 ID）
     */
    // 练习归属由调用方校验，明细表沿用练习 ID 关联。
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM t_student_answer WHERE exam_activity_id = #{practiceId} AND student_code = #{studentCode}")
    List<StudentAnswer> selectForPractice(@Param("practiceId") Long practiceId, @Param("studentCode") String studentCode);
}