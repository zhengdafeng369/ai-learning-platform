package com.ai.learning.modules.classes.convert;

import com.ai.learning.modules.classes.entity.StudentClass;
import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.classes.dto.ClassDTO;
import com.ai.learning.modules.classes.vo.ClassVO;

/**
 * 班级的 MapStruct 转换器，负责 DTO → 实体、实体 → 视图的字段级映射。
 *
 * <p>只做同名字段复制，不处理成员关系、费用或租户赋值，这些由 Service 显式处理；
 * 通过 {@link #INSTANCE} 获取单例。</p>
 */
@Mapper
public interface ClassConvert {

    ClassConvert INSTANCE = Mappers.getMapper(ClassConvert.class);

    StudentClass toEntity(ClassDTO dto);

    ClassVO toVO(StudentClass entity);

}