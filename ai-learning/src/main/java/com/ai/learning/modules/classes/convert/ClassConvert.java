package com.ai.learning.modules.classes.convert;

import com.ai.learning.modules.classes.entity.StudentClass;
import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.classes.dto.ClassDTO;
import com.ai.learning.modules.classes.vo.ClassVO;

@Mapper
public interface ClassConvert {

    ClassConvert INSTANCE = Mappers.getMapper(ClassConvert.class);

    StudentClass toEntity(ClassDTO dto);

    ClassVO toVO(StudentClass entity);

}