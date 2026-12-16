package com.ai.learning.modules.courseStudent.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.courseStudent.entity.CourseStudent;
import com.ai.learning.modules.courseStudent.dto.CourseStudentDTO;
import com.ai.learning.modules.courseStudent.vo.CourseStudentVO;

/**
 * 课程学生关联的 MapStruct 转换器，只做同名字段映射。
 *
 * <p>不校验报名状态与费用，通过 {@link #INSTANCE} 取单例。</p>
 */
@Mapper
public interface CourseStudentConvert {

    CourseStudentConvert INSTANCE = Mappers.getMapper(CourseStudentConvert.class);
    CourseStudent toEntity(CourseStudentDTO dto);
    CourseStudentVO toVO(CourseStudent entity);

}