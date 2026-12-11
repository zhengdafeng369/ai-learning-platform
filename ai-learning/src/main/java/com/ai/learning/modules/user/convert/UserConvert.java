package com.ai.learning.modules.user.convert;

import com.ai.learning.modules.user.dto.UserDTO;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.vo.UserVO;
import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;

@Mapper(componentModel = "spring")
public interface UserConvert {
    UserConvert INSTANCE = Mappers.getMapper(UserConvert.class);

    User toEntity(UserDTO dto);

    UserDTO toDTO(User user);

    UserVO toVO(User user);
}