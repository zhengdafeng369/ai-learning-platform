package com.ai.learning.modules.tenant.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.tenant.entity.Package;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * 套餐（容量规格）的读写入口，由平台侧套餐管理页使用。
 *
 * <p>继承 MyBatis-Plus 的通用 CRUD，删除为逻辑删除。套餐只提供默认限额，机构开通后使用的是
 * 拷贝到 t_tenant 的快照值，改套餐不会影响存量机构。
 */
public interface PackageService extends IService<Package> {
    /**
     * 按名称模糊、状态精确分页查询，按 sortOrder 升序返回。
     *
     * @param packageName 套餐名称，可为空表示不筛选
     * @param status      状态，可为空表示不筛选
     */
    PageResult<Package> pageQuery(Integer pageNum, Integer pageSize, String packageName, Integer status);
}