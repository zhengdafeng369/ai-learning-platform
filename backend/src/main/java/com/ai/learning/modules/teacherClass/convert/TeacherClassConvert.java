package com.ai.learning.modules.teacherClass.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.teacherClass.entity.TeacherClass;
import com.ai.learning.modules.teacherClass.dto.TeacherClassDTO;
import com.ai.learning.modules.teacherClass.vo.TeacherClassVO;

@Mapper
public interface TeacherClassConvert {

    TeacherClassConvert INSTANCE = Mappers.getMapper(TeacherClassConvert.class);
    TeacherClass toEntity(TeacherClassDTO dto);
    TeacherClassVO toVO(TeacherClass entity);

}