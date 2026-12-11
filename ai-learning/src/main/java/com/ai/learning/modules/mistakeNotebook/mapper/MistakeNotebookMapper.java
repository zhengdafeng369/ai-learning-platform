package com.ai.learning.modules.mistakeNotebook.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.mistakeNotebook.entity.MistakeNotebook;
import org.apache.ibatis.annotations.Mapper;

/**
 * 错题本，记录学生错题，用于后续练习 Mapper
 *
 * @author ph
 * @since 2026-05-17
 */
@Mapper
public interface MistakeNotebookMapper extends BaseMapper<MistakeNotebook> {

}