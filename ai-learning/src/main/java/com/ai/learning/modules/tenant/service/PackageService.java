package com.ai.learning.modules.tenant.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.tenant.entity.Package;
import com.baomidou.mybatisplus.extension.service.IService;

public interface PackageService extends IService<Package> {
    PageResult<Package> pageQuery(Integer pageNum, Integer pageSize, String packageName, Integer status);
}