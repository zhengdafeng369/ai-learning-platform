package com.ai.learning.modules.auth.service;

import com.ai.learning.modules.auth.dto.LoginDTO;
import com.ai.learning.modules.auth.vo.LoginVO;
import com.ai.learning.modules.auth.vo.TenantOptionVO;
import com.ai.learning.modules.user.entity.User;

import java.util.List;

public interface AuthService {

    void register(User user);

    LoginVO login(LoginDTO dto);

    void logout(String token);

    List<TenantOptionVO> getActiveTenantList();
}
