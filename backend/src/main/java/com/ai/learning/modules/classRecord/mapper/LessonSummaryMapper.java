package com.ai.learning.modules.classRecord.mapper;

import com.ai.learning.modules.classRecord.entity.LessonSummary;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 课次课堂总结的数据访问层，仅使用 MyBatis-Plus 基础 CRUD。
 *
 * <p>一个课次只应有一条总结，唯一性由 Service 在保存前按
 * {@code scheduleId} + {@code tenantId} 检查，不在数据库层做约束。</p>
 */
@Mapper
public interface LessonSummaryMapper extends BaseMapper<LessonSummary> {
}