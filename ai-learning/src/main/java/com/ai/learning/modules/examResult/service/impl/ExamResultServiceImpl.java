package com.ai.learning.modules.examResult.service.impl;

import com.ai.learning.modules.examResult.entity.ExamResult;
import com.ai.learning.modules.examResult.mapper.ExamResultMapper;
import com.ai.learning.modules.examResult.service.ExamResultService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 考试成绩汇总，便于快速查询和排名 服务实现类
 * </p>
 *
 * @author ph
 * @since 2026-05-17
 */
@Service
public class ExamResultServiceImpl extends ServiceImpl<ExamResultMapper, ExamResult> implements ExamResultService {

}
