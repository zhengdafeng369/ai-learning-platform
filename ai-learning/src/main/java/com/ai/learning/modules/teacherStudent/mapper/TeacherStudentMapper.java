package com.ai.learning.modules.teacherStudent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.teacherStudent.entity.TeacherStudent;
import org.apache.ibatis.annotations.Mapper;

/**
 * 老师与学生关系表 Mapper
 *
 * @author ph
 * @since 2026-05-12
 */
@Mapper
public interface TeacherStudentMapper extends BaseMapper<TeacherStudent> {

}