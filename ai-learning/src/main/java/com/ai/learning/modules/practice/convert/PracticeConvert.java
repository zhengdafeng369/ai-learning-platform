package com.ai.learning.modules.practice.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.practice.entity.Practice;
import com.ai.learning.modules.practice.dto.PracticeDTO;
import com.ai.learning.modules.practice.vo.PracticeVO;

@Mapper
public interface PracticeConvert {

    PracticeConvert INSTANCE = Mappers.getMapper(PracticeConvert.class);
    Practice toEntity(PracticeDTO dto);
    PracticeVO toVO(Practice entity);

}