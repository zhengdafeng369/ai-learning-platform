package com.ai.learning.modules.user.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.user.dto.UserQueryDTO;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.vo.UserVO;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;

public interface UserService extends IService<User> {

    boolean save(User entity);

    boolean saveWithRoles(User entity, List<Long> list);

    Boolean updateWithRoles(User entity, List<Long> roleIds);

    UserVO getDetail(Long id);

    PageResult<UserVO> pageQuery(UserQueryDTO query);

    void changePassword(Long userId, String oldPassword, String newPassword);
}