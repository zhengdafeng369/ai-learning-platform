package com.ai.learning.modules.mistakeNotebook.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.mistakeNotebook.entity.MistakeNotebook;
import com.ai.learning.modules.mistakeNotebook.dto.MistakeNotebookDTO;
import com.ai.learning.modules.mistakeNotebook.vo.MistakeNotebookVO;

@Mapper
public interface MistakeNotebookConvert {

    MistakeNotebookConvert INSTANCE = Mappers.getMapper(MistakeNotebookConvert.class);
    MistakeNotebook toEntity(MistakeNotebookDTO dto);
    MistakeNotebookVO toVO(MistakeNotebook entity);

}