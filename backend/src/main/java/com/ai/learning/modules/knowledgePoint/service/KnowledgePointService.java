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
    /**
     * 新增知识点（自动生成 code、推算层级、继承父节点的学科与机构）。
     *
     * @param node 待新增节点
     * @return 是否保存成功
     */
    boolean addNode(KnowledgePoint node);
    /**
     * 编辑知识点，仅允许修改展示属性，不改变树位置与编码。
     *
     * @param node 待更新节点，必须带 id
     * @return 是否更新成功
     */
    boolean updateNode(KnowledgePoint node);
    /**
     * 按学科查询知识点树。
     *
     * @param subject 学科，必填
     * @param grade   年级，可选，支持旧写法并归一为组合值
     * @param keyword 关键字，可选，匹配编码或名称
     * @return 树形结构
     */
    List<KnowledgePointVO> tree(String subject, String grade, String keyword); // 按学科返回树形结构
    /**
     * 查询某节点的直接下级。
     *
     * @param parentId 父节点 ID
     * @return 子节点列表
     */
    List<KnowledgePointVO> listByParent(Long parentId);
}