package com.ai.learning.modules.mistakeNotebook.service.impl;

import com.ai.learning.modules.mistakeNotebook.entity.MistakeNotebook;
import com.ai.learning.modules.mistakeNotebook.mapper.MistakeNotebookMapper;
import com.ai.learning.modules.mistakeNotebook.service.MistakeNotebookService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 错题本，记录学生错题，用于后续练习 服务实现类
 * </p>
 *
 * @author ph
 * @since 2026-05-17
 */
@Service
public class MistakeNotebookServiceImpl extends ServiceImpl<MistakeNotebookMapper, MistakeNotebook> implements MistakeNotebookService {

}
