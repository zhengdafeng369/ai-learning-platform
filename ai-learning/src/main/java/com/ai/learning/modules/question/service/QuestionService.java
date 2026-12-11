package com.ai.learning.modules.question.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.ai.learning.modules.question.entity.Question;

/**
 * 题目表，每个题目关联一个知识点（后续可扩展多知识点） Service
 *
 * @author ph
 * @since 2026-05-17
 */
public interface QuestionService extends IService<Question> {

}