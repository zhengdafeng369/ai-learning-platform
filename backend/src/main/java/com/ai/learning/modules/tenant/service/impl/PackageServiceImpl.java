package com.ai.learning.modules.tenant.service.impl;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.tenant.entity.Package;
import com.ai.learning.modules.tenant.mapper.PackageMapper;
import com.ai.learning.modules.tenant.service.PackageService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
public class PackageServiceImpl extends ServiceImpl<PackageMapper, Package> implements PackageService {

    @Override
    public PageResult<Package> pageQuery(Integer pageNum, Integer pageSize, String packageName, Integer status) {
        LambdaQueryWrapper<Package> wrapper = new LambdaQueryWrapper<Package>()
                .like(StringUtils.hasText(packageName), Package::getPackageName, packageName)
                .eq(status != null, Package::getStatus, status)
                .orderByAsc(Package::getSortOrder);

        Page<Package> page = new Page<>(pageNum, pageSize);
        Page<Package> result = this.page(page, wrapper);

        PageResult<Package> pageResult = new PageResult<>();
        pageResult.setRecords(result.getRecords());
        pageResult.setTotal(result.getTotal());
        return pageResult;
    }
}