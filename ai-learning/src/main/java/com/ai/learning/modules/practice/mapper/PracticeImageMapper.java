package com.ai.learning.modules.practice.mapper;

import com.ai.learning.modules.practice.entity.PracticeImage;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface PracticeImageMapper extends BaseMapper<PracticeImage> {
    // 可添加自定义方法，如查询最大排序号等
}