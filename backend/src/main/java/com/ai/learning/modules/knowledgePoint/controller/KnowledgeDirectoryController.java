package com.ai.learning.modules.knowledgePoint.controller;

import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.knowledgePoint.service.KnowledgeDirectory;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 教材知识点目录接口（{@code /api/knowledge/directory}），仅超级管理员可访问。
 * <p>
 * 每个方法都以 {@code subject} 为维度操作整棵目录树，并统一返回最新快照，
 * 前端无需在写操作后再请求一次；{@code id} 为空时语义由方法决定（见各方法说明）。
 */
@RestController
@RequestMapping("/api/knowledge/directory")
@RequiredArgsConstructor
public class KnowledgeDirectoryController {
    private final KnowledgeDirectory directory;
    public record Change(String id, String parentId, String name, String grade, int sortOrder, String knowledgeId, boolean createKnowledge) {}

    /** 读取指定学科的目录快照（目录节点 + 待归类知识点）。 */
    @GetMapping
    public Result<KnowledgeDirectory.Snapshot> read(@RequestParam String subject) {
        return Result.success(directory.read(subject));
    }

    /** 从模板导入目录，仅首次生效；重复调用返回现有快照而不重复导入。 */
    @PostMapping("/initialize")
    public Result<KnowledgeDirectory.Snapshot> initialize(@RequestParam String subject, @RequestBody List<KnowledgeDirectory.Entry> entries) {
        return Result.success(directory.initialize(subject, entries));
    }

    /** 新增（id 为空）或编辑（id 非空）一个目录节点。 */
    @PostMapping("/save")
    public Result<KnowledgeDirectory.Snapshot> save(@RequestParam String subject, @RequestBody Change change) {
        return Result.success(directory.save(subject, change.id(), change.parentId(), change.name(), change.grade(), change.sortOrder(), change.knowledgeId(), change.createKnowledge()));
    }

    /** 删除目录节点及其子树；id 为空表示清空该学科全部目录，知识点本身不受影响。 */
    @PostMapping("/delete")
    public Result<KnowledgeDirectory.Snapshot> delete(@RequestParam String subject, @RequestParam(required = false) String id) {
        return Result.success(directory.remove(subject, id));
    }
}
