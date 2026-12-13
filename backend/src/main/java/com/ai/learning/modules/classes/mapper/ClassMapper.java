package com.ai.learning.modules.classes.mapper;

import com.ai.learning.modules.classes.entity.StudentClass;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 班级信息表 Mapper
 *
 * @author ph
 * @since 2026-05-12
 */
@Mapper
public interface ClassMapper extends BaseMapper<StudentClass> {

}