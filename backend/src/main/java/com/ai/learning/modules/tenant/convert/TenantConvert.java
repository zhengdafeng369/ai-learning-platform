package com.ai.learning.modules.tenant.convert;

import com.ai.learning.modules.tenant.dto.TenantCreateDTO;
import com.ai.learning.modules.tenant.entity.Tenant;
import com.ai.learning.modules.tenant.vo.TenantVO;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.factory.Mappers;

@Mapper
public interface TenantConvert {

    TenantConvert INSTANCE = Mappers.getMapper(TenantConvert.class);

    @Mapping(target = "expireTime", ignore = true)
    Tenant toEntity(TenantCreateDTO dto);
    
    TenantVO toVO(Tenant entity);

}