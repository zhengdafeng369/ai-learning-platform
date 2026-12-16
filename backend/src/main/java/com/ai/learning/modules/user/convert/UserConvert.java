package com.ai.learning.modules.user.convert;

import com.ai.learning.modules.user.dto.UserDTO;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.vo.UserVO;
import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;

/**
 * 用户 DTO / 实体 / VO 之间的 MapStruct 转换器。
 *
 * <p>只做同名字段拷贝，不做校验、加密与租户解析；tenantId 等字段是否允许来自前端由调用方决定
 * （例如平台改用户时会显式把 tenantId 置空）。
 */
@Mapper(componentModel = "spring")
public interface UserConvert {
    UserConvert INSTANCE = Mappers.getMapper(UserConvert.class);

    User toEntity(UserDTO dto);

    UserDTO toDTO(User user);

    UserVO toVO(User user);
}