package com.ai.learning.modules.courseStudent.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.courseStudent.entity.CourseStudent;
import com.ai.learning.modules.courseStudent.dto.CourseStudentDTO;
import com.ai.learning.modules.courseStudent.vo.CourseStudentVO;

@Mapper
public interface CourseStudentConvert {

    CourseStudentConvert INSTANCE = Mappers.getMapper(CourseStudentConvert.class);
    CourseStudent toEntity(CourseStudentDTO dto);
    CourseStudentVO toVO(CourseStudent entity);

}