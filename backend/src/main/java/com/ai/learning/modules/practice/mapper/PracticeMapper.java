package com.ai.learning.modules.practice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.practice.entity.Practice;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户练习表，存储用户上传的试卷和答题卡信息 Mapper
 *
 * @author ph
 * @since 2026-05-19
 */
@Mapper
public interface PracticeMapper extends BaseMapper<Practice> {

}