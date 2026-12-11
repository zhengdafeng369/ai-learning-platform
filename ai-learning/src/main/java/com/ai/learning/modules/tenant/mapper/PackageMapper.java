package com.ai.learning.modules.tenant.mapper;

import com.ai.learning.modules.tenant.entity.Package;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 套餐 Mapper 接口
 *
 * @author system
 * @since 2026-06-15
 */
@Mapper
public interface PackageMapper extends BaseMapper<Package> {

    // MyBatis-Plus 的 BaseMapper 已提供常用CRUD方法
    // 如需自定义SQL，在此添加
}