package com.ai.learning.modules.course.mapper;

import com.ai.learning.modules.course.entity.CourseSchedule;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 排课数据访问层，仅提供 MyBatis-Plus 基础 CRUD，不含自定义 SQL。
 *
 * <p>复杂查询与并发加锁（{@code SELECT ... FOR UPDATE}）由 Service 层通过
 * 条件构造器拼装，因此本接口不需要写 XML；涉及课时统计的跨表查询
 * 走 JdbcTemplate，不在这里扩展。</p>
 */
@Mapper
public interface CourseScheduleMapper extends BaseMapper<CourseSchedule> {
}