package com.ai.learning.modules.studentParent.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.ai.learning.modules.studentParent.entity.StudentParent;

/**
 * 学生与家长关系表 Service
 *
 * <p>只提供 MyBatis-Plus 的通用 CRUD，没有绑定/解绑的业务规则（唯一性、同机构校验、绑定时间维护）；
 * 需要这些规则时应在本接口扩展方法，而不是在 Controller 里裸调 save/updateById。
 *
 * @author ph
 * @since 2026-05-12
 */
public interface StudentParentService extends IService<StudentParent> {

}