package com.ai.learning.modules.studentParent.service.impl;

import com.ai.learning.modules.studentParent.entity.StudentParent;
import com.ai.learning.modules.studentParent.mapper.StudentParentMapper;
import com.ai.learning.modules.studentParent.service.StudentParentService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 学生与家长关系表 服务实现类：仅委托 MyBatis-Plus 通用 CRUD，无自定义逻辑，
 * 因此不做事务包装与跨表校验。
 * </p>
 *
 * @author ph
 * @since 2026-05-12
 */
@Service
public class StudentParentServiceImpl extends ServiceImpl<StudentParentMapper, StudentParent> implements StudentParentService {

}
