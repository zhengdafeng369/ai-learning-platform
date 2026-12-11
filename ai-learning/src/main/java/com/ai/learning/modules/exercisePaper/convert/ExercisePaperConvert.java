package com.ai.learning.modules.exercisePaper.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.exercisePaper.entity.ExercisePaper;
import com.ai.learning.modules.exercisePaper.dto.ExercisePaperDTO;
import com.ai.learning.modules.exercisePaper.vo.ExercisePaperVO;

@Mapper
public interface ExercisePaperConvert {

    ExercisePaperConvert INSTANCE = Mappers.getMapper(ExercisePaperConvert.class);
    ExercisePaper toEntity(ExercisePaperDTO dto);
    ExercisePaperVO toVO(ExercisePaper entity);

}