package com.ai.learning.modules.classRecord.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.classRecord.entity.ClassRecord;
import com.ai.learning.modules.classRecord.dto.ClassRecordDTO;
import com.ai.learning.modules.classRecord.vo.ClassRecordVO;

@Mapper
public interface ClassRecordConvert {

    ClassRecordConvert INSTANCE = Mappers.getMapper(ClassRecordConvert.class);
    ClassRecord toEntity(ClassRecordDTO dto);
    ClassRecordVO toVO(ClassRecord entity);

}