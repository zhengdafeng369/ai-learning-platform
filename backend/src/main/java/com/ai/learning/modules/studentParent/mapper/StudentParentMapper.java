package com.ai.learning.modules.studentParent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.studentParent.entity.StudentParent;
import org.apache.ibatis.annotations.Mapper;

/**
 * 学生与家长关系表 Mapper
 *
 * @author ph
 * @since 2026-05-12
 */
@Mapper
public interface StudentParentMapper extends BaseMapper<StudentParent> {

}