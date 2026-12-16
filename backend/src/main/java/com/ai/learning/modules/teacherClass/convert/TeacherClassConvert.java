package com.ai.learning.modules.teacherClass.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.teacherClass.entity.TeacherClass;
import com.ai.learning.modules.teacherClass.dto.TeacherClassDTO;
import com.ai.learning.modules.teacherClass.vo.TeacherClassVO;

/**
 * 教师班级关系的 MapStruct 转换器，只做同名字段映射。
 *
 * <p>不处理角色校验与租户赋值；通过 {@link #INSTANCE} 取单例。</p>
 */
@Mapper
public interface TeacherClassConvert {

    TeacherClassConvert INSTANCE = Mappers.getMapper(TeacherClassConvert.class);
    TeacherClass toEntity(TeacherClassDTO dto);
    TeacherClassVO toVO(TeacherClass entity);

}