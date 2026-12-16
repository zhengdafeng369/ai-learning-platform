package com.ai.learning.modules.studentAnswer.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.ai.learning.modules.studentAnswer.entity.StudentAnswer;

/**
 * 学生每道题的答题明细，记录对错、得分和错误原因 Service
 *
 * <p>只有通用 CRUD，不包含判分、汇总或错题归类逻辑；这些在 practice 模块中实现。
 * 批量写入时应由调用方保证同一练习+学生的明细幂等（重批时先删后插或整体替换）。
 *
 * @author ph
 * @since 2026-05-17
 */
public interface StudentAnswerService extends IService<StudentAnswer> {

}