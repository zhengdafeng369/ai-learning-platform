package com.ai.learning.modules.knowledgePoint.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.knowledgePoint.entity.KnowledgePoint;
import org.apache.ibatis.annotations.Mapper;

/**
 * 知识点表，支持树形结构 Mapper
 *
 * @author ph
 * @since 2026-05-17
 */
@Mapper
public interface KnowledgePointMapper extends BaseMapper<KnowledgePoint> {

}