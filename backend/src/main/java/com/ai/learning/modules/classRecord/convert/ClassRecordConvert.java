package com.ai.learning.modules.classRecord.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.classRecord.entity.ClassRecord;
import com.ai.learning.modules.classRecord.dto.ClassRecordDTO;
import com.ai.learning.modules.classRecord.vo.ClassRecordVO;

/**
 * 上课记录的 MapStruct 转换器，负责 DTO 与实体、实体与视图的字段映射。
 *
 * <p>只做同名字段复制，不计算课时也不赋值租户；通过 {@link #INSTANCE} 取单例。</p>
 */
@Mapper
public interface ClassRecordConvert {

    ClassRecordConvert INSTANCE = Mappers.getMapper(ClassRecordConvert.class);
    ClassRecord toEntity(ClassRecordDTO dto);
    ClassRecordVO toVO(ClassRecord entity);

}