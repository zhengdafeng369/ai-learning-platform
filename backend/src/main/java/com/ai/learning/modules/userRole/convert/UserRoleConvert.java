package com.ai.learning.modules.userRole.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.userRole.entity.UserRole;
import com.ai.learning.modules.userRole.dto.UserRoleDTO;
import com.ai.learning.modules.userRole.vo.UserRoleVO;

@Mapper
public interface UserRoleConvert {

    UserRoleConvert INSTANCE = Mappers.getMapper(UserRoleConvert.class);
    UserRole toEntity(UserRoleDTO dto);
    UserRoleVO toVO(UserRole entity);

}