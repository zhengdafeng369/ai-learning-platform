package com.ai.learning.modules.tenant.mapper;

import com.ai.learning.modules.tenant.entity.Tenant;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 机构信息表 Mapper
 *
 * @author ph
 * @since 2026-05-12
 */
@Mapper
public interface TenantMapper extends BaseMapper<Tenant> {

}