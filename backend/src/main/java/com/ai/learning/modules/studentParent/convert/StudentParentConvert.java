package com.ai.learning.modules.studentParent.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.studentParent.entity.StudentParent;
import com.ai.learning.modules.studentParent.dto.StudentParentDTO;
import com.ai.learning.modules.studentParent.vo.StudentParentVO;

/**
 * 学生-家长关系 DTO / 实体 / VO 的 MapStruct 转换器，只做同名字段拷贝。
 * 绑定时间、解绑时间、tenant_id 等字段需由调用方显式设置，转换不会自动补齐。
 */
@Mapper
public interface StudentParentConvert {

    StudentParentConvert INSTANCE = Mappers.getMapper(StudentParentConvert.class);
    StudentParent toEntity(StudentParentDTO dto);
    StudentParentVO toVO(StudentParent entity);

}