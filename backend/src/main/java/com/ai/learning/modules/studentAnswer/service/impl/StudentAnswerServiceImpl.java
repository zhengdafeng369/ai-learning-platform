package com.ai.learning.modules.studentAnswer.service.impl;

import com.ai.learning.modules.studentAnswer.entity.StudentAnswer;
import com.ai.learning.modules.studentAnswer.mapper.StudentAnswerMapper;
import com.ai.learning.modules.studentAnswer.service.StudentAnswerService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 学生每道题的答题明细，记录对错、得分和错误原因 服务实现类：仅委托 MyBatis-Plus 通用 CRUD，
 * 无判分与汇总逻辑。
 * </p>
 *
 * @author ph
 * @since 2026-05-17
 */
@Service
public class StudentAnswerServiceImpl extends ServiceImpl<StudentAnswerMapper, StudentAnswer> implements StudentAnswerService {

}
