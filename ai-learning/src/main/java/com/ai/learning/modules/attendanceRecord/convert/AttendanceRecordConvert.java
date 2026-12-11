package com.ai.learning.modules.attendanceRecord.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.attendanceRecord.entity.AttendanceRecord;
import com.ai.learning.modules.attendanceRecord.dto.AttendanceRecordDTO;
import com.ai.learning.modules.attendanceRecord.vo.AttendanceRecordVO;

@Mapper
public interface AttendanceRecordConvert {

    AttendanceRecordConvert INSTANCE =
            Mappers.getMapper(AttendanceRecordConvert.class);

    AttendanceRecord toEntity(AttendanceRecordDTO dto);

    AttendanceRecordVO toVO(AttendanceRecord entity);

}