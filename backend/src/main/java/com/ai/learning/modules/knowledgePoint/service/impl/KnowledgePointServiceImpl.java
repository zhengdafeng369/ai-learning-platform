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

/**
 * 知识点维护与查询服务。
 * <p>
 * 结构约定：节点通过 parentId 组树，level 由父节点推算，编写时不要手动指定；code 在新增时一次性生成
 * （{@code KP-} + UUID）后不再变化，改名与移动都不会影响已有引用，外部引用请使用 code 而不是名称。
 * <p>
 * 年级字段统一使用 {@code GradeCatalog} 的 12 个「学段+年级」组合值：写入前用
 * {@code fromKnowledgeLabel} 把题库写法（一年级/七年级/高一）转成组合值，筛选前用 {@code normalize}，
 * 任何绕过 GradeCatalog 的读写都会造成同一学年出现多种写法而查不到数据。
 * <p>
 * 删除是逻辑删除（{@code deleted}），查询默认已排除已删除记录，不要写物理删除。
 */
@Slf4j
@Service
public class KnowledgePointServiceImpl extends ServiceImpl<KnowledgePointMapper, KnowledgePoint> implements KnowledgePointService {

    /**
     * 新增知识点节点。
     * <p>
     * 顶级节点（parentId 为空或 0）必须带学科，由调用方提供；子节点则继承父节点的学科、机构与年级，
     * 并自动计算层级，避免前端传错导致跨学科挂载。教材小节只校验格式（如 {@code 1-2}）。
     *
     * @param node 待新增节点，id 会被清空
     * @return 保存成功返回 true
     */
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

    /**
     * 编辑知识点：只允许修改名称、年级、排序、状态等展示属性。
     * <p>
     * 传入对象中的 code、parentId、level、subject 会被强制清空，即本接口不支持移动节点或改学科；
     * 需要调整层级请在目录维护里操作，避免子树层级错乱。
     *
     * @param node 待更新节点，必须带 id
     * @return 更新成功返回 true
     */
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

    /**
     * 查询知识点树。
     *
     * @param subject 学科，必填
     * @param grade   年级，可为空；传旧写法时会归一成组合值再匹配
     * @param keyword 关键字，对编码或名称模糊匹配
     * @return 树形结构；父节点不在结果集中的节点会作为顶级节点返回，保证不丢数据
     */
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


    /**
     * 查询某个节点的直接下级（仅启用且未删除），用于目录逐级展开。
     *
     * @param parentId 父节点 ID
     * @return 子节点列表，按排序号升序
     */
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