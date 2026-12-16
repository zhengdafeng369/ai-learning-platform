package com.ai.learning.modules.tenant.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.tenant.entity.Package;
import com.ai.learning.modules.tenant.service.PackageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 平台侧的套餐（容量规格）维护接口，配置学生/教师名额、AI 月调用额度、存储上限与价格。
 *
 * <p>只维护套餐定义本身，不负责把套餐套用到机构：机构在开通、改套餐时会把当时的限额快照拷贝到
 * t_tenant，因此事后修改套餐不会回写已开通机构的限额。删除为逻辑删除，仍需注意历史机构对套餐的引用。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/saas/package")
@Tag(name = "套餐管理")
public class PackageController extends BaseController {

    private final PackageService packageService;

    @GetMapping("/page")
    @Operation(summary = "分页查询套餐")
    public Result<PageResult<Package>> page(
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "10") Integer pageSize,
            @RequestParam(required = false) String packageName,
            @RequestParam(required = false) Integer status) {
        return success(packageService.pageQuery(pageNum, pageSize, packageName, status));
    }

    @GetMapping("/{id}")
    @Operation(summary = "套餐详情")
    public Result<Package> detail(@PathVariable Long id) {
        return success(packageService.getById(id));
    }

    @PostMapping
    @Operation(summary = "新增套餐")
    public Result<Void> add(@RequestBody Package entity) {
        packageService.save(entity);
        return success();
    }

    @PutMapping("/{id}")
    @Operation(summary = "编辑套餐")
    public Result<Void> update(@PathVariable Long id, @RequestBody Package entity) {
        entity.setId(id);
        packageService.updateById(entity);
        return success();
    }

    /**
     * 逻辑删除套餐。已按该套餐开通的机构保留原本拷贝的限额，不会被连带修改；
     * 之后新建/改套餐时若引用到已删除的套餐会被判为「套餐不存在或已下架」。
     */
    @DeleteMapping("/{id}")
    @Operation(summary = "删除套餐")
    public Result<Void> delete(@PathVariable Long id) {
        packageService.removeById(id);
        return success();
    }
}