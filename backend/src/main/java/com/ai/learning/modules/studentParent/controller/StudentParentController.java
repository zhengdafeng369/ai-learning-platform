package com.ai.learning.modules.studentParent.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.studentParent.convert.StudentParentConvert;
import com.ai.learning.modules.studentParent.service.StudentParentService;
import com.ai.learning.modules.studentParent.entity.StudentParent;
import com.ai.learning.modules.studentParent.dto.StudentParentDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 学生-家长绑定关系的维护接口（家长账号可与多个学生绑定，一个学生也可有多个家长联系人）。
 *
 * <p>现状是脚手架式实现：只做按主键的增改查删，没有机构管理员校验，也没有校验学生/家长
 * 是否同一机构（关联表虽然有 tenant_id，但入参不接收，由实体默认值/当前上下文决定）。
 * 解绑业务上应把 bindStatus 改为 0 并记录 unbindTime，而不是物理删行，否则会丢失绑定历史。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/studentParent")
@Tag(name = "学生与家长关系表")
public class StudentParentController extends BaseController {

    private final StudentParentService  studentParentService;

    /**
     * 新增
     */
    /**
     * 新建绑定关系：直接落库，未校验学生与家长是否存在、是否同机构、是否重复绑定。
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Boolean> add(@Validated @RequestBody StudentParentDTO dto){
        StudentParent entity = StudentParentConvert.INSTANCE.toEntity(dto);
        studentParentService.save(entity);
        return success(true);
    }

    /**
     * 修改
     */
    /**
     * 更新绑定关系：按主键更新非空字段，入参需带 id。
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Boolean   > update(@Validated @RequestBody StudentParentDTO dto){
        StudentParent entity = StudentParentConvert.INSTANCE.toEntity(dto);
        studentParentService.updateById(entity);
        return success(true);
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<StudentParent> detail(Long id){

        return success(
                studentParentService.getById(id)
        );
    }

    /**
     * 删除
     */
    /**
     * 删除绑定关系：逻辑删除，仅从列表中移除，不写解绑时间。
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        studentParentService.removeById(id);

        return success();
    }

}