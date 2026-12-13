package com.ai.learning.modules.examActivity.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.examActivity.entity.ExamActivity;
import com.ai.learning.modules.examActivity.dto.ExamActivityDTO;
import com.ai.learning.modules.examActivity.vo.ExamActivityVO;

@Mapper
public interface ExamActivityConvert {

    ExamActivityConvert INSTANCE = Mappers.getMapper(ExamActivityConvert.class);
    ExamActivity toEntity(ExamActivityDTO dto);
    ExamActivityVO toVO(ExamActivity entity);

}