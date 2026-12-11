package com.ai.learning.modules.teacherStudent.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.teacherStudent.entity.TeacherStudent;
import com.ai.learning.modules.teacherStudent.dto.TeacherStudentDTO;
import com.ai.learning.modules.teacherStudent.vo.TeacherStudentVO;

@Mapper
public interface TeacherStudentConvert {

    TeacherStudentConvert INSTANCE = Mappers.getMapper(TeacherStudentConvert.class);
    TeacherStudent toEntity(TeacherStudentDTO dto);
    TeacherStudentVO toVO(TeacherStudent entity);

}