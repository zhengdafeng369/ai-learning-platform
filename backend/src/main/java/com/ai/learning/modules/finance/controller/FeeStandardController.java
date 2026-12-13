package com.ai.learning.modules.finance.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.finance.entity.FeeStandard;
import com.ai.learning.modules.finance.service.FeeStandardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/finance/fee")
@Tag(name = "收费标准管理")
public class FeeStandardController extends BaseController {

    private final FeeStandardService feeStandardService;
    private final com.ai.learning.modules.teacherStudent.service.StaffAccess access;

    @GetMapping("/page")
    @Operation(summary = "分页查询收费标准")
    public Result<PageResult<FeeStandard>> page(
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "10") Integer pageSize,
            @RequestParam(required = false) String courseName,
            @RequestParam(required = false) String priceType) {
        return success(feeStandardService.pageQuery(pageNum, pageSize, courseName, priceType));
    }

    @GetMapping("/{id}")
    @Operation(summary = "查询收费标准详情")
    public Result<FeeStandard> detail(@PathVariable Long id) {
        return success(feeStandardService.getById(id));
    }

    @PostMapping
    @Operation(summary = "新增收费标准")
    public Result<Void> add(@RequestBody FeeStandard entity) {
        entity.setTenantId(access.targetTenant(entity.getTenantId()));
        feeStandardService.save(entity);
        return success();
    }

    @PutMapping("/{id}")
    @Operation(summary = "编辑收费标准")
    public Result<Void> update(@PathVariable Long id, @RequestBody FeeStandard entity) {
        FeeStandard current = feeStandardService.getById(id);
        if (current == null) throw new com.ai.learning.framework.exception.BusinessException("收费标准不存在");
        entity.setTenantId(current.getTenantId());
        entity.setId(id);
        log.info("Updating fee standard with id={}, courseType={}, courseName={}, priceType={}, price={}, unit={}, status={}",
                entity.getId(), entity.getCourseType(), entity.getCourseName(), entity.getPriceType(),
                entity.getPrice(), entity.getUnit(), entity.getStatus());
        feeStandardService.updateById(entity);
        return success();
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除收费标准")
    public Result<Void> delete(@PathVariable Long id) {
        feeStandardService.removeById(id);
        return success();
    }
}