package com.ai.learning.modules.learningFeedback.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.learningFeedback.entity.LearningFeedback;
import com.ai.learning.modules.learningFeedback.dto.LearningFeedbackDTO;
import com.ai.learning.modules.learningFeedback.vo.LearningFeedbackVO;

/**
 * 学习反馈 DTO / 实体 / VO 的 MapStruct 转换器，实现由编译期生成。
 * <p>
 * 只做同名字段拷贝，不处理反馈类型校验与已读状态，这些必须在服务层完成。
 */
@Mapper
public interface LearningFeedbackConvert {

    LearningFeedbackConvert INSTANCE = Mappers.getMapper(LearningFeedbackConvert.class);
    /** DTO 转实体，仅做同名字段拷贝。 */
    LearningFeedback toEntity(LearningFeedbackDTO dto);
    /** 实体转 VO，仅做同名字段拷贝。 */
    LearningFeedbackVO toVO(LearningFeedback entity);

}