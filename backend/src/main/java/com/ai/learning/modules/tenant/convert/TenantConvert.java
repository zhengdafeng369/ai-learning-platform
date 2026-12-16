package com.ai.learning.modules.tenant.convert;

import com.ai.learning.modules.tenant.dto.TenantCreateDTO;
import com.ai.learning.modules.tenant.entity.Tenant;
import com.ai.learning.modules.tenant.vo.TenantVO;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.factory.Mappers;

/**
 * 租户实体与 DTO/VO 之间的 MapStruct 转换器。
 *
 * <p>只做字段同名拷贝：expireTime 由服务端按开通时间或续费规则计算，故在 toEntity 中显式忽略；
 * 套餐名称、各类用量统计等派生字段也不在此处理，由 TenantServiceImpl 另行填充。
 */
@Mapper
public interface TenantConvert {

    TenantConvert INSTANCE = Mappers.getMapper(TenantConvert.class);

    @Mapping(target = "expireTime", ignore = true)
    Tenant toEntity(TenantCreateDTO dto);
    
    TenantVO toVO(Tenant entity);

}