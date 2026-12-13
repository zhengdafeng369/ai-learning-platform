package com.ai.learning.modules.knowledgePoint.service;

import com.ai.learning.modules.knowledgePoint.vo.KnowledgePointVO;
import com.baomidou.mybatisplus.extension.service.IService;
import com.ai.learning.modules.knowledgePoint.entity.KnowledgePoint;

import java.util.List;

/**
 * 知识点表，支持树形结构 Service
 *
 * @author ph
 * @since 2026-05-17
 */
public interface KnowledgePointService extends IService<KnowledgePoint> {
    boolean addNode(KnowledgePoint node);
    boolean updateNode(KnowledgePoint node);
    List<KnowledgePointVO> tree(String subject, String grade, String keyword); // 按学科返回树形结构
    List<KnowledgePointVO> listByParent(Long parentId);
}