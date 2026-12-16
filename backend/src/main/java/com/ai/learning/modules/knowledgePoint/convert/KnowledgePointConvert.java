package com.ai.learning.modules.knowledgePoint.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.knowledgePoint.entity.KnowledgePoint;
import com.ai.learning.modules.knowledgePoint.dto.KnowledgePointDTO;
import com.ai.learning.modules.knowledgePoint.vo.KnowledgePointVO;

/**
 * 知识点 DTO / 实体 / VO 的 MapStruct 转换器，实现由编译期生成。
 * <p>
 * 字段同名直接映射，不做业务校验与年级归一，因此转换后仍需走服务层的校验；
 * 使用单例 {@code INSTANCE}，不要在业务代码里自行 new。
 */
@Mapper
public interface KnowledgePointConvert {

    KnowledgePointConvert INSTANCE = Mappers.getMapper(KnowledgePointConvert.class);
    /** DTO 转实体，仅做字段拷贝。 */
    KnowledgePoint toEntity(KnowledgePointDTO dto);
    /** 实体转 VO，仅做字段拷贝，不填充子节点。 */
    KnowledgePointVO toVO(KnowledgePoint entity);

}