package com.ai.learning.modules.auth.convert;

import com.ai.learning.modules.auth.dto.RegisterDTO;
import com.ai.learning.modules.user.entity.User;
import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;

/**
 * 注册 DTO 到用户实体的 MapStruct 转换器。
 *
 * <p>只做同名字段拷贝，不做角色归一、密码加密与租户校验——这些必须在 AuthService / AccountRecovery
 * 里完成，转换结果不能直接落库。
 */
@Mapper
public interface AuthConvert {

    AuthConvert INSTANCE = Mappers.getMapper(AuthConvert.class);

    User toEntity(RegisterDTO dto);


}