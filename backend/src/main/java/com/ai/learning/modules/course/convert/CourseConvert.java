package com.ai.learning.modules.course.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.course.entity.Course;
import com.ai.learning.modules.course.dto.CourseDTO;
import com.ai.learning.modules.course.vo.CourseVO;

/**
 * 课程主数据的 MapStruct 转换器，DTO/实体/视图互转。
 *
 * <p>编译期生成实现，字段名一致即自动映射，不做业务校验与租户赋值；
 * 通过 {@link #INSTANCE} 取单例，不要在业务代码里 new。</p>
 */
@Mapper
public interface CourseConvert {

    CourseConvert INSTANCE = Mappers.getMapper(CourseConvert.class);
    Course toEntity(CourseDTO dto);
    CourseVO toVO(Course entity);

}