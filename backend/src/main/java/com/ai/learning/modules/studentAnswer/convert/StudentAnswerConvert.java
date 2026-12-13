package com.ai.learning.modules.studentAnswer.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.studentAnswer.entity.StudentAnswer;
import com.ai.learning.modules.studentAnswer.dto.StudentAnswerDTO;
import com.ai.learning.modules.studentAnswer.vo.StudentAnswerVO;

@Mapper
public interface StudentAnswerConvert {

    StudentAnswerConvert INSTANCE = Mappers.getMapper(StudentAnswerConvert.class);
    StudentAnswer toEntity(StudentAnswerDTO dto);
    StudentAnswerVO toVO(StudentAnswer entity);

}