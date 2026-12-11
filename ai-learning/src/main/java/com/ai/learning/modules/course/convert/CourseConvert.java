package com.ai.learning.modules.course.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.course.entity.Course;
import com.ai.learning.modules.course.dto.CourseDTO;
import com.ai.learning.modules.course.vo.CourseVO;

@Mapper
public interface CourseConvert {

    CourseConvert INSTANCE = Mappers.getMapper(CourseConvert.class);
    Course toEntity(CourseDTO dto);
    CourseVO toVO(Course entity);

}