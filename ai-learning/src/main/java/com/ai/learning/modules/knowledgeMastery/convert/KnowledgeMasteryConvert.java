package com.ai.learning.modules.knowledgeMastery.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.knowledgeMastery.entity.KnowledgeMastery;
import com.ai.learning.modules.knowledgeMastery.dto.KnowledgeMasteryDTO;
import com.ai.learning.modules.knowledgeMastery.vo.KnowledgeMasteryVO;

@Mapper
public interface KnowledgeMasteryConvert {

    KnowledgeMasteryConvert INSTANCE = Mappers.getMapper(KnowledgeMasteryConvert.class);
    KnowledgeMastery toEntity(KnowledgeMasteryDTO dto);
    KnowledgeMasteryVO toVO(KnowledgeMastery entity);

}