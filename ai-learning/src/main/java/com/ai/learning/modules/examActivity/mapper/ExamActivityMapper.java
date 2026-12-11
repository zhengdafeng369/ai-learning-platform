package com.ai.learning.modules.examActivity.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.examActivity.entity.ExamActivity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 考试活动表，代表一次考试或一套试卷的元数据 Mapper
 *
 * @author ph
 * @since 2026-05-17
 */
@Mapper
public interface ExamActivityMapper extends BaseMapper<ExamActivity> {

}