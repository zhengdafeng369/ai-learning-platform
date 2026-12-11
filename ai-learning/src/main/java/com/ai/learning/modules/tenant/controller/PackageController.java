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

    @DeleteMapping("/{id}")
    @Operation(summary = "删除套餐")
    public Result<Void> delete(@PathVariable Long id) {
        packageService.removeById(id);
        return success();
    }
}