package com.ai.learning.modules.studentParent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.studentParent.entity.StudentParent;
import org.apache.ibatis.annotations.Mapper;

/**
 * 学生与家长关系表 Mapper
 *
 * <p>目前依赖实体上的 @TableLogic 处理软删除，按学生或家长批量查询请用 LambdaQueryWrapper，
 * 不要在 XML 里手写 SQL 而漏掉 deleted 条件。
 *
 * @author ph
 * @since 2026-05-12
 */
@Mapper
public interface StudentParentMapper extends BaseMapper<StudentParent> {

}