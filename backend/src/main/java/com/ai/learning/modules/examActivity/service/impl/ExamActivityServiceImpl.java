package com.ai.learning.modules.examActivity.service.impl;

import com.ai.learning.modules.examActivity.entity.ExamActivity;
import com.ai.learning.modules.examActivity.mapper.ExamActivityMapper;
import com.ai.learning.modules.examActivity.service.ExamActivityService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 考试活动表，代表一次考试或一套试卷的元数据 服务实现类
 * </p>
 *
 * @author ph
 * @since 2026-05-17
 */
@Service
public class ExamActivityServiceImpl extends ServiceImpl<ExamActivityMapper, ExamActivity> implements ExamActivityService {

}
