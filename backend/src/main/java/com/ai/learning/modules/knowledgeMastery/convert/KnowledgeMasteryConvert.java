package com.ai.learning.modules.knowledgeMastery.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.knowledgeMastery.entity.KnowledgeMastery;
import com.ai.learning.modules.knowledgeMastery.dto.KnowledgeMasteryDTO;
import com.ai.learning.modules.knowledgeMastery.vo.KnowledgeMasteryVO;

/**
 * 掌握度 DTO / 实体 / VO 的 MapStruct 转换器，实现由编译期生成。
 * <p>
 * 仅按同名属性拷贝，studentId 与 studentCode 名称不同，无法自动映射，需要手工赋值。
 */
@Mapper
public interface KnowledgeMasteryConvert {

    KnowledgeMasteryConvert INSTANCE = Mappers.getMapper(KnowledgeMasteryConvert.class);
    /** DTO 转实体，仅做同名字段拷贝。 */
    KnowledgeMastery toEntity(KnowledgeMasteryDTO dto);
    /** 实体转 VO，仅做同名字段拷贝。 */
    KnowledgeMasteryVO toVO(KnowledgeMastery entity);

}