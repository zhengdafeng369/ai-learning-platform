package com.ai.learning.modules.studentAnswer.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.studentAnswer.entity.StudentAnswer;
import com.ai.learning.modules.studentAnswer.dto.StudentAnswerDTO;
import com.ai.learning.modules.studentAnswer.vo.StudentAnswerVO;

/**
 * 答题明细 DTO / 实体 / VO 的 MapStruct 转换器，只做同名字段拷贝。
 *
 * <p>DTO 用 studentId(Long)、实体用 studentCode(String)，二者不会被自动映射，
 * 调用方需要显式转换，否则写入的明细会挂不到学生上。
 */
@Mapper
public interface StudentAnswerConvert {

    StudentAnswerConvert INSTANCE = Mappers.getMapper(StudentAnswerConvert.class);
    StudentAnswer toEntity(StudentAnswerDTO dto);
    StudentAnswerVO toVO(StudentAnswer entity);

}