package com.ai.learning.modules.exercisePaper.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.exercisePaper.entity.ExercisePaper;
import com.ai.learning.modules.exercisePaper.dto.ExercisePaperDTO;
import com.ai.learning.modules.exercisePaper.vo.ExercisePaperVO;

/**
 * ExercisePaper 与 DTO/VO 的 MapStruct 转换器，实现类在编译期生成，统一通过 INSTANCE 访问。
 *
 * <p>仅做同名字段拷贝：id、租户、时间戳、deleted 不在 DTO 中，转换后需由服务层补齐；
 * questions 为 JSON 字符串，这里不做序列化/反序列化。</p>
 */
@Mapper
public interface ExercisePaperConvert {

    ExercisePaperConvert INSTANCE = Mappers.getMapper(ExercisePaperConvert.class);

    /**
     * DTO 转实体，未声明字段保持 null。
     */
    ExercisePaper toEntity(ExercisePaperDTO dto);

    /**
     * 实体转展示对象，字段一一同名映射，不计算总分或状态。
     */
    ExercisePaperVO toVO(ExercisePaper entity);

}