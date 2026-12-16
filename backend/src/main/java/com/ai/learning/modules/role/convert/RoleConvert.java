package com.ai.learning.modules.role.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.role.entity.Role;
import com.ai.learning.modules.role.dto.RoleDTO;
import com.ai.learning.modules.role.vo.RoleVO;

/**
 * 角色 DTO / 实体 / VO 的 MapStruct 转换器，只做同名字段拷贝，不含唯一性校验。
 */
@Mapper
public interface RoleConvert {

    RoleConvert INSTANCE = Mappers.getMapper(RoleConvert.class);
    Role toEntity(RoleDTO dto);
    RoleVO toVO(Role entity);

}