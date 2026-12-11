package com.ai.learning.modules.learningFeedback.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.learningFeedback.entity.LearningFeedback;
import com.ai.learning.modules.learningFeedback.dto.LearningFeedbackDTO;
import com.ai.learning.modules.learningFeedback.vo.LearningFeedbackVO;

@Mapper
public interface LearningFeedbackConvert {

    LearningFeedbackConvert INSTANCE = Mappers.getMapper(LearningFeedbackConvert.class);
    LearningFeedback toEntity(LearningFeedbackDTO dto);
    LearningFeedbackVO toVO(LearningFeedback entity);

}