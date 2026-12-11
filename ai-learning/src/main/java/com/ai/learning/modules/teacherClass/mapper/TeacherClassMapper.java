package com.ai.learning.modules.teacherClass.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.teacherClass.entity.TeacherClass;
import org.apache.ibatis.annotations.Mapper;

/**
 * 老师与班级关系表 Mapper
 *
 * @author ph
 * @since 2026-05-12
 */
@Mapper
public interface TeacherClassMapper extends BaseMapper<TeacherClass> {

}