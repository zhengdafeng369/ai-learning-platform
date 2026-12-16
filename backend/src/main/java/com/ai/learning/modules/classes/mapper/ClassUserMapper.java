package com.ai.learning.modules.classes.mapper;

import com.ai.learning.modules.classes.entity.ClassUser;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 班级成员关系的数据访问层，仅使用 MyBatis-Plus 基础 CRUD。
 *
 * <p>成员的批量筛选与名额校验由 Service 层用条件构造器完成；
 * 退班操作走状态失效而非物理删除，因此这里不需要自定义 SQL。</p>
 */
@Mapper
public interface ClassUserMapper extends BaseMapper<ClassUser> {
}