package com.ai.learning.modules.knowledgePoint.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.knowledgePoint.convert.KnowledgePointConvert;
import com.ai.learning.modules.knowledgePoint.service.KnowledgePointService;
import com.ai.learning.modules.knowledgePoint.entity.KnowledgePoint;
import com.ai.learning.modules.knowledgePoint.dto.KnowledgePointDTO;
import com.ai.learning.modules.knowledgePoint.vo.KnowledgePointVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import java.util.List;

@RestController
@RequestMapping("/api/knowledge")
@RequiredArgsConstructor
public class KnowledgePointController extends BaseController {

    private final KnowledgePointService knowledgePointService;

    @PostMapping("/add")
    public Result<KnowledgePointVO> add(@Valid @RequestBody KnowledgePointDTO dto) {
        KnowledgePoint entity = KnowledgePointConvert.INSTANCE.toEntity(dto);
        knowledgePointService.addNode(entity);
        return Result.success(KnowledgePointConvert.INSTANCE.toVO(entity));
    }

    @PostMapping("/update")
    public Result<Boolean> update(@Valid @RequestBody KnowledgePointDTO dto) {
        KnowledgePoint entity = KnowledgePointConvert.INSTANCE.toEntity(dto);
        return Result.success(knowledgePointService.updateNode(entity));
    }

    @PostMapping("/delete")
    public Result<Boolean> delete(@RequestParam Long id) {
        return Result.success(knowledgePointService.removeById(id));
    }

    @GetMapping("/detail")
    public Result<KnowledgePointVO> detail(@RequestParam Long id) {
        KnowledgePoint entity = knowledgePointService.getById(id);
        return Result.success(KnowledgePointConvert.INSTANCE.toVO(entity));
    }

    @GetMapping("/tree")
    public Result<List<KnowledgePointVO>> tree(@RequestParam String subject,
                                               @RequestParam(required = false) String grade,
                                               @RequestParam(required = false) String keyword) {
        return Result.success(knowledgePointService.tree(subject, grade, keyword));
    }

    @GetMapping("/list-by-parent")
    public Result<List<KnowledgePointVO>> listByParent(@RequestParam Long parentId) {
        return Result.success(knowledgePointService.listByParent(parentId));
    }
}