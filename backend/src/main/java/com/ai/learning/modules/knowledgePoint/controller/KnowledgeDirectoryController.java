package com.ai.learning.modules.knowledgePoint.controller;

import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.knowledgePoint.service.KnowledgeDirectory;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/knowledge/directory")
@RequiredArgsConstructor
public class KnowledgeDirectoryController {
    private final KnowledgeDirectory directory;
    public record Change(String id, String parentId, String name, String grade, int sortOrder, String knowledgeId, boolean createKnowledge) {}

    @GetMapping
    public Result<KnowledgeDirectory.Snapshot> read(@RequestParam String subject) {
        return Result.success(directory.read(subject));
    }

    @PostMapping("/initialize")
    public Result<KnowledgeDirectory.Snapshot> initialize(@RequestParam String subject, @RequestBody List<KnowledgeDirectory.Entry> entries) {
        return Result.success(directory.initialize(subject, entries));
    }

    @PostMapping("/save")
    public Result<KnowledgeDirectory.Snapshot> save(@RequestParam String subject, @RequestBody Change change) {
        return Result.success(directory.save(subject, change.id(), change.parentId(), change.name(), change.grade(), change.sortOrder(), change.knowledgeId(), change.createKnowledge()));
    }

    @PostMapping("/delete")
    public Result<KnowledgeDirectory.Snapshot> delete(@RequestParam String subject, @RequestParam(required = false) String id) {
        return Result.success(directory.remove(subject, id));
    }
}
