package com.ai.learning.modules.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.user.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 账号表 Mapper：除 MyBatis-Plus 通用 CRUD 外，提供少量登录与统计用的手写 SQL。
 *
 * <p>统计类方法（正常/禁用/在线/新增用户）供控制台使用，均排除逻辑删除数据；
 * 手写 SQL 不参与全局租户拦截，跨机构统计正是依赖这一点，业务查询请勿照抄。
 */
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

    /**
     * 记录一次登录：刷新最近登录时间、IP 并累加登录次数（login_count 为空时按 0 起算）。
     */
    @Update("UPDATE t_user SET last_login_time = NOW(), last_login_ip = #{ip}, login_count = IFNULL(login_count,0) + 1 WHERE id = #{userId}")
    int updateLoginInfo(@Param("userId") Long userId, @Param("ip") String ip);

    /**
     * 近 15 分钟内有登录行为的账号数，作为「在线用户」的近似口径。
     */
    @Select("SELECT COUNT(*) FROM t_user WHERE last_login_time >= DATE_SUB(NOW(), INTERVAL 15 MINUTE) AND deleted = 0")
    int countOnlineUsers();

    @Select("SELECT COUNT(*) FROM t_user WHERE create_time >= #{start} AND deleted = 0")
    long countCreatedAfter(@Param("start") LocalDateTime start);
}