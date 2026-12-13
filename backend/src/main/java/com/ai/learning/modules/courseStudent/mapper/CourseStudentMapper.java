package com.ai.learning.modules.courseStudent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.courseStudent.entity.CourseStudent;
import org.apache.ibatis.annotations.Mapper;

/**
 * 课程学生关联表 Mapper
 *
 * @author ph
 * @since 2026-05-12
 */
@Mapper
public interface CourseStudentMapper extends BaseMapper<CourseStudent> {

}