package com.ai.learning.modules.knowledgePoint.service;

import com.ai.learning.framework.common.GradeCatalog;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.knowledgePoint.entity.KnowledgePoint;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Statement;
import java.util.*;

/**
 * 教材知识点目录维护：把平台知识点挂到「学科 → 目录节点」的可编辑树上。
 * <p>
 * 与 {@code t_knowledge_point} 的关系：目录节点可以关联一个知识点（knowledge_id），也可以只是纯目录；
 * 未关联任何目录的知识点通过 {@link Snapshot#unassigned()} 暴露为「待归类」。删除目录只删链接，
 * 知识点本身保留，因此历史引用不会失效。
 * <p>
 * 并发约定：写操作先执行 {@link #lock} 对学科级范围行加锁，把同一学科的编辑串行化；
 * 初始化用主键 {@code INSERT IGNORE} 保证多标签页同时导入只成功一次。
 * 年级一律经 {@code GradeCatalog} 归一，读出来的值也是组合值。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeDirectory {
    private final JdbcTemplate db;
    private final KnowledgePointService points;
    public record Node(String id, String parentId, String name, String grade, int sortOrder, String knowledgeId) {}
    public record Entry(String name, String grade, String knowledgeId, List<Entry> children) {}
    public record Snapshot(List<Node> nodes, List<Node> unassigned, boolean initialized) {}

    /**
     * 读取某学科的目录快照。
     *
     * @param subject 学科
     * @return 目录节点、待归类知识点，以及该学科是否已初始化过目录
     */
    public Snapshot read(String subject) {
        var nodes = db.query("""
                SELECT d.id,d.parent_id,COALESCE(k.name,d.name),d.grade,d.sort_order,d.knowledge_id
                FROM t_knowledge_directory d LEFT JOIN t_knowledge_point k ON k.id=d.knowledge_id
                WHERE d.subject=? ORDER BY d.sort_order,d.id
                """, (rs, i) -> new Node(rs.getString(1), rs.getString(2), rs.getString(3),
                GradeCatalog.normalize(rs.getString(4)), rs.getInt(5), rs.getString(6)), subject);
        var unassigned = db.query("""
                SELECT k.id,k.name,k.grade FROM t_knowledge_point k
                LEFT JOIN t_knowledge_directory d ON d.knowledge_id=k.id
                WHERE k.subject=? AND k.deleted=0 AND d.id IS NULL ORDER BY k.name,k.id
                """, (rs, i) -> new Node(rs.getString(1), "0", rs.getString(2),
                GradeCatalog.normalize(rs.getString(3)), 0, rs.getString(1)), subject);
        boolean initialized = db.queryForObject("SELECT COUNT(*) FROM t_knowledge_directory_scope WHERE subject=?", Integer.class, subject) > 0;
        return new Snapshot(nodes, unassigned, initialized);
    }

    /**
     * 新增或编辑一个目录节点。
     * <p>
     * id 为空表示新增：{@code createKnowledge} 为 true 时顺带创建知识点，否则只能挂载尚未归类的既有知识点。
     * id 非空表示编辑：会同步改写所关联知识点的名称，并校验不能把节点移动到自己或自己的后代下面。
     * 该方法在学科级锁内执行，结束后返回最新快照，调用方无需再查一次。
     *
     * @param subject         学科
     * @param id              目录节点 ID，为 null 表示新增
     * @param parentId        父节点 ID，null 视为根
     * @param name            节点名称，1–100 字
     * @param grade           年级，可传题库写法，内部归一为组合值
     * @param order           同级排序号
     * @param knowledgeId     关联的知识点 ID，可为空
     * @param createKnowledge 新增时是否同时创建知识点
     * @return 保存后的目录快照
     */
    @Transactional
    public Snapshot save(String subject, String id, String parentId, String name, String grade, int order, String knowledgeId, boolean createKnowledge) {
        grade = GradeCatalog.fromKnowledgeLabel(grade);
        if (grade != null && !GradeCatalog.GRADES.contains(grade)) throw new BusinessException("请选择有效的年级");
        lock(subject);
        var snapshot = read(subject);
        var byId = new HashMap<String, Node>();
        snapshot.nodes().forEach(node -> byId.put(node.id(), node));
        String parent = parentId == null ? "0" : parentId;
        for (String cursor = parent; !"0".equals(cursor); ) {
            if (cursor.equals(id)) throw new BusinessException("不能移动到自己或自己的子节点");
            Node ancestor = byId.get(cursor);
            if (ancestor == null) throw new BusinessException("上级目录不存在");
            cursor = ancestor.parentId();
        }
        if (id == null) {
            String label = checkedName(name);
            if (createKnowledge && knowledgeId == null) {
                var point = new KnowledgePoint();
                point.setName(label);
                point.setSubject(subject);
                point.setGrade(grade);
                points.addNode(point);
                knowledgeId = point.getId().toString();
            } else if (knowledgeId != null && !isUnassigned(snapshot, knowledgeId))
                throw new BusinessException("该知识点已归类或不存在");
            insert(subject, parent, label, grade, order, knowledgeId);
        } else {
            Node existing = byId.get(id);
            if (existing == null) throw new BusinessException("目录节点不存在");
            if (existing.knowledgeId() != null) {
                db.update("UPDATE t_knowledge_point SET name=? WHERE id=? AND deleted=0 AND subject=?",
                        checkedName(name), existing.knowledgeId(), subject);
            }
            db.update("UPDATE t_knowledge_directory SET parent_id=?,name=?,grade=?,sort_order=? WHERE id=? AND subject=?",
                    parent, checkedName(name), grade, order, id, subject);
        }
        log.info("保存知识点目录 subject={}, id={}, parent={}, knowledgeId={}",subject,id,parent,knowledgeId);
        return read(subject);
    }

    /**
     * 删除目录节点及其整棵子树（只删目录链接，不删知识点）。
     *
     * @param subject 学科
     * @param id      节点 ID，为 null 表示清空该学科整棵目录树
     * @return 删除后的目录快照，原知识点会重新出现在待归类中
     */
    @Transactional
    public Snapshot remove(String subject, String id) {
        lock(subject);
        var nodes = read(subject).nodes();
        if (id == null) {
            db.update("DELETE FROM t_knowledge_directory WHERE subject=?", subject);
        } else {
            var branches = new HashMap<String, List<String>>();
            for (Node node : nodes) branches.computeIfAbsent(node.parentId(), key -> new ArrayList<>()).add(node.id());
            var pending = new ArrayDeque<String>();
            pending.add(id);
            while (!pending.isEmpty()) {
                String current = pending.removeFirst();
                pending.addAll(branches.getOrDefault(current, List.of()));
                db.update("DELETE FROM t_knowledge_directory WHERE id=? AND subject=?", current, subject);
            }
        }
        // 目录链接删除后，原知识点会回到待归类，历史引用仍持有原 ID。
        log.info("删除知识点目录 subject={}, branch={}",subject,id);
        return read(subject);
    }

    /**
     * 从模板批量导入目录（仅首次生效）。
     * <p>
     * 幂等：若该学科已初始化过，直接返回当前快照而不重复导入。导入时每个知识点只能出现一次，
     * 重复或不存在都会整体回滚；层级超过 32 层或节点超过 3000 个会被拒绝，防止异常模板拖垮接口。
     *
     * @param subject 学科
     * @param entries 目录树模板
     * @return 导入后的目录快照
     */
    @Transactional
    public Snapshot initialize(String subject, List<Entry> entries) {
        // 数据库唯一主键保证两个管理页同时打开时最多导入一次。
        if (db.update("INSERT IGNORE INTO t_knowledge_directory_scope(subject) VALUES(?)",subject) == 0) return read(subject);
        var available = new HashSet<String>();
        read(subject).unassigned().forEach(node -> available.add(node.id()));
        seed(subject, "0", entries, available, 1);
        return read(subject);
    }

    private void seed(String subject, String parent, List<Entry> entries, Set<String> available, int depth) {
        if (entries == null) return;
        if (depth > 32 || entries.size() > 3000) throw new BusinessException("目录过深或节点过多");
        int order = 0;
        for (Entry entry : entries) {
            String point = entry.knowledgeId();
            if (point != null && !available.remove(point)) throw new BusinessException("知识点重复或不存在");
            String id = insert(subject, parent, checkedName(entry.name()), entry.grade(), order++, point);
            if (entry.children() != null && !entry.children().isEmpty()) seed(subject, id, entry.children(), available, depth + 1);
        }
    }

    private boolean isUnassigned(Snapshot snapshot, String knowledgeId) {
        return snapshot.unassigned().stream().anyMatch(node -> node.id().equals(knowledgeId));
    }

    private String insert(String subject, String parent, String name, String grade, int order, String point) {
        var key = new GeneratedKeyHolder();
        db.update(connection -> {
            var sql = connection.prepareStatement("""
                    INSERT INTO t_knowledge_directory(subject,parent_id,name,grade,sort_order,knowledge_id) VALUES(?,?,?,?,?,?)
                    """, Statement.RETURN_GENERATED_KEYS);
            sql.setString(1, subject);
            sql.setString(2, parent);
            sql.setString(3, name);
            sql.setString(4, GradeCatalog.fromKnowledgeLabel(grade));
            sql.setInt(5, order);
            sql.setString(6, point);
            return sql;
        }, key);
        return Objects.requireNonNull(key.getKey()).toString();
    }

    private void lock(String subject) {
        db.update("INSERT IGNORE INTO t_knowledge_directory_scope(subject) VALUES(?)",subject);
        db.queryForList("SELECT subject FROM t_knowledge_directory_scope WHERE subject=? FOR UPDATE", String.class, subject);
    }

    private static String checkedName(String name) {
        if (name == null || name.isBlank() || name.strip().length() > 100) throw new BusinessException("请输入 1 至 100 字的名称");
        return name.strip();
    }
}
