package com.ai.learning.modules.knowledgePoint.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.knowledgePoint.entity.KnowledgePoint;
import com.ai.learning.modules.knowledgePoint.dto.KnowledgePointDTO;
import com.ai.learning.modules.knowledgePoint.vo.KnowledgePointVO;

@Mapper
public interface KnowledgePointConvert {

    KnowledgePointConvert INSTANCE = Mappers.getMapper(KnowledgePointConvert.class);
    KnowledgePoint toEntity(KnowledgePointDTO dto);
    KnowledgePointVO toVO(KnowledgePoint entity);

}