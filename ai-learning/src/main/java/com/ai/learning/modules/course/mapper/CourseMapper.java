package com.ai.learning.modules.course.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.course.entity.Course;
import org.apache.ibatis.annotations.Mapper;

/**
 * 课程信息表 Mapper
 *
 * @author ph
 * @since 2026-05-12
 */
@Mapper
public interface CourseMapper extends BaseMapper<Course> {

}