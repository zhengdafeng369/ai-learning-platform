package com.ai.learning.modules.examResult.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.examResult.entity.ExamResult;
import org.apache.ibatis.annotations.Mapper;

/**
 * 考试成绩汇总，便于快速查询和排名 Mapper
 *
 * @author ph
 * @since 2026-05-17
 */
@Mapper
public interface ExamResultMapper extends BaseMapper<ExamResult> {

}