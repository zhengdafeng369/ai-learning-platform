package com.ai.learning.modules.studentUpload.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.studentUpload.service.StudentUploadService;
import com.ai.learning.modules.studentUpload.entity.StudentUpload;
import com.ai.learning.modules.studentUpload.dto.StudentUploadDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 学生答题卡（试卷图片）上传记录的维护接口。
 *
 * <p>脚手架实现：add / update 未实现，只返回成功；detail / delete 按主键直连，未校验机构归属，
 * 且不清理已上传的图片文件。真实的图片接收、切片与批改流程走 practice / ocr 相关接口，
 * 本表只是上传留痕。并发更新 status 时注意「待批改→批改中」不是幂等的，应由批改方保证不重复处理。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/studentUpload")
@Tag(name = "学生答题卡上传记录")
public class StudentUploadController extends BaseController {

    private final StudentUploadService  studentUploadService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody StudentUploadDTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody StudentUploadDTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<StudentUpload> detail(Long id){

        return success(
                studentUploadService.getById(id)
        );
    }

    /**
     * 删除
     */
    /**
     * 删除上传记录（逻辑删除）；不会删除磁盘上的答题卡图片，也不回退批改结果。
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        studentUploadService.removeById(id);

        return success();
    }

}