package com.ai.learning.modules.examResult.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.examResult.entity.ExamResult;
import com.ai.learning.modules.examResult.dto.ExamResultDTO;
import com.ai.learning.modules.examResult.vo.ExamResultVO;

@Mapper
public interface ExamResultConvert {

    ExamResultConvert INSTANCE = Mappers.getMapper(ExamResultConvert.class);
    ExamResult toEntity(ExamResultDTO dto);
    ExamResultVO toVO(ExamResult entity);

}