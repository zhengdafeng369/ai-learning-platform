package com.ai.learning.modules.studentUpload.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.studentUpload.entity.StudentUpload;
import com.ai.learning.modules.studentUpload.dto.StudentUploadDTO;
import com.ai.learning.modules.studentUpload.vo.StudentUploadVO;

/**
 * 上传记录 DTO / 实体 / VO 的 MapStruct 转换器，只做同名字段拷贝；
 * tenant_id、上传时间等需由调用方补齐。
 */
@Mapper
public interface StudentUploadConvert {

    StudentUploadConvert INSTANCE = Mappers.getMapper(StudentUploadConvert.class);
    StudentUpload toEntity(StudentUploadDTO dto);
    StudentUploadVO toVO(StudentUpload entity);

}