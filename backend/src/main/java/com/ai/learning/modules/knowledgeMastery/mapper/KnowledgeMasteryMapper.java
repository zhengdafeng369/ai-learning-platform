package com.ai.learning.modules.knowledgeMastery.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.knowledgeMastery.entity.KnowledgeMastery;
import org.apache.ibatis.annotations.Mapper;

/**
 * 学生知识点掌握度，用于动态跟踪学习效果 Mapper
 *
 * @author ph
 * @since 2026-05-17
 */
@Mapper
public interface KnowledgeMasteryMapper extends BaseMapper<KnowledgeMastery> {

}