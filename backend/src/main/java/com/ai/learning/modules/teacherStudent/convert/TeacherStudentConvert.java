package com.ai.learning.modules.teacherStudent.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.teacherStudent.entity.TeacherStudent;
import com.ai.learning.modules.teacherStudent.dto.TeacherStudentDTO;
import com.ai.learning.modules.teacherStudent.vo.TeacherStudentVO;

/**
 * 教师学生关系的 MapStruct 转换器，只做同名字段映射。
 *
 * <p>不校验机构与角色，也不处理绑定状态；通过 {@link #INSTANCE} 取单例。</p>
 */
@Mapper
public interface TeacherStudentConvert {

    TeacherStudentConvert INSTANCE = Mappers.getMapper(TeacherStudentConvert.class);
    TeacherStudent toEntity(TeacherStudentDTO dto);
    TeacherStudentVO toVO(TeacherStudent entity);

}