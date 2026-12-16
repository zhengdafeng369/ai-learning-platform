package com.ai.learning.modules.userRole.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.userRole.entity.UserRole;
import com.ai.learning.modules.userRole.dto.UserRoleDTO;
import com.ai.learning.modules.userRole.vo.UserRoleVO;

/**
 * 用户-角色关联的 MapStruct 转换器，只做 userId / roleId 的同名拷贝，不做存在性与租户校验。
 */
@Mapper
public interface UserRoleConvert {

    UserRoleConvert INSTANCE = Mappers.getMapper(UserRoleConvert.class);
    UserRole toEntity(UserRoleDTO dto);
    UserRoleVO toVO(UserRole entity);

}