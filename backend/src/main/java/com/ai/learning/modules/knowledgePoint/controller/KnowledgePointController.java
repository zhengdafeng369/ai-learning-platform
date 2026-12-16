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

/**
 * 知识点维护与查询接口（{@code /api/knowledge}，不含目录树接口）。
 * <p>
 * 权限：读取（GET）对所有登录用户开放；新增、修改、删除在安全配置中限定为超级管理员，
 * 因为知识点库是全平台共享数据。接口只做 DTO 与实体互转，校验与层级计算在
 * {@code KnowledgePointServiceImpl} 中完成。
 */
@RestController
@RequestMapping("/api/knowledge")
@RequiredArgsConstructor
public class KnowledgePointController extends BaseController {

    private final KnowledgePointService knowledgePointService;

    /** 新增知识点，返回落库后的节点（含生成的 id 与 code）。 */
    @PostMapping("/add")
    public Result<KnowledgePointVO> add(@Valid @RequestBody KnowledgePointDTO dto) {
        KnowledgePoint entity = KnowledgePointConvert.INSTANCE.toEntity(dto);
        knowledgePointService.addNode(entity);
        return Result.success(KnowledgePointConvert.INSTANCE.toVO(entity));
    }

    /** 编辑知识点，只能改展示属性，不支持移动节点或改学科。 */
    @PostMapping("/update")
    public Result<Boolean> update(@Valid @RequestBody KnowledgePointDTO dto) {
        KnowledgePoint entity = KnowledgePointConvert.INSTANCE.toEntity(dto);
        return Result.success(knowledgePointService.updateNode(entity));
    }

    /** 逻辑删除知识点（写入 deleted 标记，不物理删除，历史引用仍能解析）。 */
    @PostMapping("/delete")
    public Result<Boolean> delete(@RequestParam Long id) {
        return Result.success(knowledgePointService.removeById(id));
    }

    /** 查询知识点详情；不存在时返回空数据体而不是报错。 */
    @GetMapping("/detail")
    public Result<KnowledgePointVO> detail(@RequestParam Long id) {
        KnowledgePoint entity = knowledgePointService.getById(id);
        return Result.success(KnowledgePointConvert.INSTANCE.toVO(entity));
    }

    /**
     * 查询知识点树。
     *
     * @param subject 学科，必填
     * @param grade   年级，可选；旧写法会被归一为组合值
     * @param keyword 关键字，可选，匹配编码或名称
     */
    @GetMapping("/tree")
    public Result<List<KnowledgePointVO>> tree(@RequestParam String subject,
                                               @RequestParam(required = false) String grade,
                                               @RequestParam(required = false) String keyword) {
        return Result.success(knowledgePointService.tree(subject, grade, keyword));
    }

    /** 查询某节点的直接下级（仅启用未删除）。 */
    @GetMapping("/list-by-parent")
    public Result<List<KnowledgePointVO>> listByParent(@RequestParam Long parentId) {
        return Result.success(knowledgePointService.listByParent(parentId));
    }
}