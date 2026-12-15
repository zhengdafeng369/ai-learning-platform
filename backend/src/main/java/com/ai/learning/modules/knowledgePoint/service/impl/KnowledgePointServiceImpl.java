package com.ai.learning.modules.knowledgePoint.service.impl;

import com.ai.learning.framework.common.GradeCatalog;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.knowledgePoint.convert.KnowledgePointConvert;
import com.ai.learning.modules.knowledgePoint.entity.KnowledgePoint;
import com.ai.learning.modules.knowledgePoint.mapper.KnowledgePointMapper;
import com.ai.learning.modules.knowledgePoint.service.KnowledgePointService;
import com.ai.learning.modules.knowledgePoint.vo.KnowledgePointVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
public class KnowledgePointServiceImpl extends ServiceImpl<KnowledgePointMapper, KnowledgePoint> implements KnowledgePointService {

    @Override
    public boolean addNode(KnowledgePoint node) {
        validateCurriculumSection(node);
        node.setId(null);
        node.setName(node.getName().strip());
        // 独立编码避免改名或新增同级节点时改变已有引用。
        node.setCode("KP-" + UUID.randomUUID());
        Long parentId = node.getParentId();
        if (parentId == null || parentId == 0L) {
            if (!StringUtils.hasText(node.getSubject())) throw new BusinessException("请选择学科");
            node.setParentId(0L);
            node.setLevel(1);
        } else {
            KnowledgePoint parent = getById(parentId);
            if (parent == null) throw new BusinessException("上级知识点不存在");
            node.setCurriculumSection(null);
            node.setSubject(parent.getSubject());
            node.setTenantId(parent.getTenantId());
            node.setLevel((parent.getLevel() == null ? 1 : parent.getLevel()) + 1);
            if (!StringUtils.hasText(node.getGrade())) node.setGrade(parent.getGrade());
        }
        if (node.getStatus() == null) node.setStatus(1);
        node.setGrade(GradeCatalog.fromKnowledgeLabel(node.getGrade()));
        if (!save(node)) throw new BusinessException("知识点保存失败");
        log.info("新增知识点 id={}, parentId={}, level={}", node.getId(), node.getParentId(), node.getLevel());
        return true;
    }

    @Override
    public boolean updateNode(KnowledgePoint node) {
        if (node.getId() == null) throw new BusinessException("请选择要编辑的知识点");
        validateCurriculumSection(node);
        // 普通编辑保留编码和树位置，避免修改父节点后留下错误的子树层级。
        node.setCode(null);
        node.setParentId(null);
        node.setLevel(null);
        node.setSubject(null);
        node.setName(node.getName().strip());
        node.setGrade(GradeCatalog.fromKnowledgeLabel(node.getGrade()));
        if (!updateById(node)) throw new BusinessException("知识点不存在或已删除");
        log.info("编辑知识点 id={}", node.getId());
        return true;
    }

    private void validateCurriculumSection(KnowledgePoint node) {
        String section = node.getCurriculumSection();
        if (section != null && !section.matches("[1-9][0-9]?-(?:[1-9][0-9]?)")) {
            throw new BusinessException("教材小节格式无效");
        }
    }

    @Override
    public List<KnowledgePointVO> tree(String subject, String grade, String keyword) {
        log.info("查询知识点树形结构，参数：subject={}, grade={}, keyword={}", subject, grade, keyword);

        LambdaQueryWrapper<KnowledgePoint> wrapper = new LambdaQueryWrapper<>();
        // 学科必填
        wrapper.eq(KnowledgePoint::getSubject, subject);
        // 年级：只有非空且非空字符串时才添加条件
        if (StringUtils.hasText(grade)) {
            wrapper.eq(KnowledgePoint::getGrade, GradeCatalog.normalize(grade));
        }
        // 关键词：对编码或名称进行模糊查询
        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(KnowledgePoint::getCode, keyword)
                    .or()
                    .like(KnowledgePoint::getName, keyword));
        }
        wrapper.orderByAsc(KnowledgePoint::getSortOrder, KnowledgePoint::getId);

        List<KnowledgePoint> list = this.list(wrapper);
        log.info("查询到 {} 条记录", list.size());

        if (list.isEmpty()) {
            return Collections.emptyList();
        }

        // 转换为 VO
        List<KnowledgePointVO> voList = list.stream()
                .map(KnowledgePointConvert.INSTANCE::toVO)
                .collect(Collectors.toList());
        // 构建树形结构（确保父节点存在，如果父节点不在结果集中，子节点会作为顶级节点）
        List<KnowledgePointVO> tree = buildTree(voList);
        log.info("构建树形结构完成，根节点数：{}", tree.size());
        return tree;
    }


    @Override
    public List<KnowledgePointVO> listByParent(Long parentId) {
        LambdaQueryWrapper<KnowledgePoint> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(KnowledgePoint::getParentId, parentId)
                .eq(KnowledgePoint::getStatus, 1)
                .eq(KnowledgePoint::getDeleted, false)
                .orderByAsc(KnowledgePoint::getSortOrder);
        List<KnowledgePoint> list = this.list(wrapper);
        return list.stream()
                .map(KnowledgePointConvert.INSTANCE::toVO)
                .collect(Collectors.toList());
    }

    private List<KnowledgePointVO> buildTree(List<KnowledgePointVO> nodes) {
        // 收集所有节点的 ID，用于判断父节点是否存在
        Set<Long> allIds = nodes.stream().map(KnowledgePointVO::getId).collect(Collectors.toSet());

        // 找出所有可作为根节点的节点：parentId == 0 或者 parentId 不在 allIds 中（父节点缺失）
        List<KnowledgePointVO> rootNodes = nodes.stream()
                .filter(node -> node.getParentId() == null || node.getParentId() == 0L || !allIds.contains(node.getParentId()))
                .collect(Collectors.toList());

        // 对每个根节点递归构建子树
        for (KnowledgePointVO root : rootNodes) {
            buildChildren(root, nodes, allIds);
        }
        return rootNodes;
    }

    private void buildChildren(KnowledgePointVO parent, List<KnowledgePointVO> allNodes, Set<Long> allIds) {
        List<KnowledgePointVO> children = allNodes.stream()
                .filter(node -> node.getParentId() != null && node.getParentId().equals(parent.getId()))
                .collect(Collectors.toList());
        if (!children.isEmpty()) {
            parent.setChildren(children);
            for (KnowledgePointVO child : children) {
                buildChildren(child, allNodes, allIds);
            }
        }
    }
}