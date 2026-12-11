package com.ai.learning.modules.auth.convert;

import com.ai.learning.modules.auth.dto.RegisterDTO;
import com.ai.learning.modules.user.entity.User;
import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;

@Mapper
public interface AuthConvert {

    AuthConvert INSTANCE = Mappers.getMapper(AuthConvert.class);

    User toEntity(RegisterDTO dto);


}