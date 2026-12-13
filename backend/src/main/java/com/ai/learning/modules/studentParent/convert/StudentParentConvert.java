package com.ai.learning.modules.studentParent.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.studentParent.entity.StudentParent;
import com.ai.learning.modules.studentParent.dto.StudentParentDTO;
import com.ai.learning.modules.studentParent.vo.StudentParentVO;

@Mapper
public interface StudentParentConvert {

    StudentParentConvert INSTANCE = Mappers.getMapper(StudentParentConvert.class);
    StudentParent toEntity(StudentParentDTO dto);
    StudentParentVO toVO(StudentParent entity);

}