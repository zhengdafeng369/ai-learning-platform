package com.ai.learning.modules.question.service.impl;

import com.ai.learning.modules.question.entity.Question;
import com.ai.learning.modules.question.mapper.QuestionMapper;
import com.ai.learning.modules.question.service.QuestionService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 题目表，每个题目关联一个知识点（后续可扩展多知识点） 服务实现类
 * </p>
 *
 * @author ph
 * @since 2026-05-17
 */
@Service
public class QuestionServiceImpl extends ServiceImpl<QuestionMapper, Question> implements QuestionService {

}
