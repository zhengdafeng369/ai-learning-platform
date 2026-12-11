package com.ai.learning.modules.question.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.question.entity.Question;
import com.ai.learning.modules.question.dto.QuestionDTO;
import com.ai.learning.modules.question.vo.QuestionVO;

@Mapper
public interface QuestionConvert {

    QuestionConvert INSTANCE = Mappers.getMapper(QuestionConvert.class);
    Question toEntity(QuestionDTO dto);
    QuestionVO toVO(Question entity);

}