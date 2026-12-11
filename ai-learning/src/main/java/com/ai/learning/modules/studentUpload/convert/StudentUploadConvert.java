package com.ai.learning.modules.studentUpload.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.studentUpload.entity.StudentUpload;
import com.ai.learning.modules.studentUpload.dto.StudentUploadDTO;
import com.ai.learning.modules.studentUpload.vo.StudentUploadVO;

@Mapper
public interface StudentUploadConvert {

    StudentUploadConvert INSTANCE = Mappers.getMapper(StudentUploadConvert.class);
    StudentUpload toEntity(StudentUploadDTO dto);
    StudentUploadVO toVO(StudentUpload entity);

}