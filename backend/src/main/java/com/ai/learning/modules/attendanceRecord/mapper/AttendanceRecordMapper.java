package com.ai.learning.modules.attendanceRecord.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.attendanceRecord.entity.AttendanceRecord;
import org.apache.ibatis.annotations.Mapper;

/**
 * 课程考勤记录表 Mapper
 *
 * @author ph
 * @since 2026-05-11
 */
@Mapper
public interface AttendanceRecordMapper
extends BaseMapper<AttendanceRecord> {

}