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

    /**
     * 分页查询套餐（容量规格）列表。
     *
     * @param pageNum     页码，从 1 开始，缺省 1
     * @param pageSize    每页条数，缺省 10
     * @param packageName 套餐名称关键字，为空表示不限
     * @param status      套餐状态，为空表示不限
     * @return 分页结果，仅含套餐定义本身，不含按套餐开通的机构限额快照
     */
    @GetMapping("/page")
    @Operation(summary = "分页查询套餐")
    public Result<PageResult<Package>> page(
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "10") Integer pageSize,
            @RequestParam(required = false) String packageName,
            @RequestParam(required = false) Integer status) {
        return success(packageService.pageQuery(pageNum, pageSize, packageName, status));
    }

    /**
     * 按 ID 查询套餐详情。
     *
     * @param id 套餐 ID
     * @return 套餐定义；不存在时返回成功结果但数据为空，不抛业务异常
     */
    @GetMapping("/{id}")
    @Operation(summary = "套餐详情")
    public Result<Package> detail(@PathVariable Long id) {
        return success(packageService.getById(id));
    }

    /**
     * 新增套餐（容量规格）。
     * <p>
     * 副作用：写库插入 t_package 一行。此处不做唯一性/合法性业务校验，字段约束由实体与数据库承担；
     * 新增的套餐只影响此后开通或改套餐的机构，不会回写已开通机构已拷贝的限额。
     *
     * @param entity 套餐定义（学生/教师名额、AI 月调用额度、存储上限、价格等）
     * @return 空结果，无业务异常分支
     */
    @PostMapping
    @Operation(summary = "新增套餐")
    public Result<Void> add(@RequestBody Package entity) {
        packageService.save(entity);
        return success();
    }

    /**
     * 编辑套餐，路径 ID 会覆盖请求体中的 ID。
     * <p>
     * 副作用：写库按 ID 更新非空字段。修改只对之后开通/改套餐的机构生效，
     * 已开通机构在 t_tenant 上的限额快照不会被回写。
     *
     * @param id     套餐 ID
     * @param entity 待更新的套餐字段
     * @return 空结果，无业务异常分支
     */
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