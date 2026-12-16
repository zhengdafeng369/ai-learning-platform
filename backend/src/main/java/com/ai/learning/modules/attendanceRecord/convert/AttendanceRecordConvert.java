package com.ai.learning.modules.attendanceRecord.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.attendanceRecord.entity.AttendanceRecord;
import com.ai.learning.modules.attendanceRecord.dto.AttendanceRecordDTO;
import com.ai.learning.modules.attendanceRecord.vo.AttendanceRecordVO;

/**
 * 考勤记录的 MapStruct 转换器，只做同名字段映射。
 *
 * <p>不计算出勤结果也不校验租户；通过 {@link #INSTANCE} 取单例。</p>
 */
@Mapper
public interface AttendanceRecordConvert {

    AttendanceRecordConvert INSTANCE =
            Mappers.getMapper(AttendanceRecordConvert.class);

    AttendanceRecord toEntity(AttendanceRecordDTO dto);

    AttendanceRecordVO toVO(AttendanceRecord entity);

}