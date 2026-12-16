package com.ai.learning.modules.practice.mapper;

import com.ai.learning.modules.practice.entity.PracticeImage;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 练习图片明细 Mapper，仅用 MyBatis-Plus 通用 CRUD，无自定义 SQL。
 *
 * <p>该表没有 tenant_id 列，租户隔离通过 practiceId 间接保证：调用方必须先确认练习属于当前租户，
 * 不能直接按图片 ID 读写。
 */
@Mapper
public interface PracticeImageMapper extends BaseMapper<PracticeImage> {
    // 可添加自定义方法，如查询最大排序号等
}