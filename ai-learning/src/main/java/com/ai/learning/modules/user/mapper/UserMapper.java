package com.ai.learning.modules.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.user.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

@Mapper
public interface UserMapper extends BaseMapper<User> {

    @Select("SELECT * FROM t_user WHERE username = #{username} AND deleted = 0")
    User selectByUsername(@Param("username") String username);

    @Select("SELECT COUNT(*) FROM t_user WHERE username = #{username} AND deleted = 0")
    int countByUsername(@Param("username") String username);

    @Select("SELECT COUNT(*) FROM t_user WHERE status = 1 AND deleted = 0")
    long countNormalUsers();

    @Select("SELECT COUNT(*) FROM t_user WHERE status = 0 AND deleted = 0")
    long countDisabledUsers();

    @Select("SELECT COUNT(*) FROM t_user WHERE user_type = #{userType} AND deleted = 0")
    long countByUserType(@Param("userType") Byte userType);

    @Update("UPDATE t_user SET last_login_time = NOW(), last_login_ip = #{ip}, login_count = IFNULL(login_count,0) + 1 WHERE id = #{userId}")
    int updateLoginInfo(@Param("userId") Long userId, @Param("ip") String ip);

    @Select("SELECT COUNT(*) FROM t_user WHERE last_login_time >= DATE_SUB(NOW(), INTERVAL 15 MINUTE) AND deleted = 0")
    int countOnlineUsers();

    @Select("SELECT COUNT(*) FROM t_user WHERE create_time >= #{start} AND deleted = 0")
    long countCreatedAfter(@Param("start") LocalDateTime start);
}