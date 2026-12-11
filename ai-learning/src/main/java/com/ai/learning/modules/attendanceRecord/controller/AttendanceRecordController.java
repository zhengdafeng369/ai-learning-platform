package com.ai.learning.modules.attendanceRecord.controller;

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.attendanceRecord.convert.AttendanceRecordConvert;
import com.ai.learning.modules.attendanceRecord.service.AttendanceRecordService;
import com.ai.learning.modules.attendanceRecord.entity.AttendanceRecord;
import com.ai.learning.modules.attendanceRecord.dto.AttendanceRecordDTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/attendanceRecord")
@Tag(name = "课程考勤记录表")
public class AttendanceRecordController extends BaseController {

    private final AttendanceRecordService  attendanceRecordService;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Boolean> add(@Validated @RequestBody AttendanceRecordDTO dto){
        AttendanceRecord entity = AttendanceRecordConvert.INSTANCE.toEntity(dto);
        return success(attendanceRecordService.save(entity));
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Boolean> update(@Validated @RequestBody AttendanceRecordDTO dto){
        AttendanceRecord entity = AttendanceRecordConvert.INSTANCE.toEntity(dto);
        return success(attendanceRecordService.updateById(entity));
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<AttendanceRecord> detail(Long id){

        return success(
                attendanceRecordService.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        attendanceRecordService.removeById(id);

        return success();
    }

}