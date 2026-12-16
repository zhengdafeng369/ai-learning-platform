package com.ai.learning.modules.user.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户信息响应对象，同时用于用户详情、列表与「当前登录人」接口。
 *
 * <p>id 用字符串序列化，避免前端 JS 精度丢失；idCard 原样返回，脱敏（如 /api/user/info 只留后 4 位）
 * 由控制器按场景决定，不要指望本 VO 自动脱敏。
 * 教师扩展（subject/baseSalary/...）与学生扩展（grade/address/joinTime）字段只对相应角色有值。
 */
@Data
public class UserVO {
    private String registrationSource;


    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String userName;
    private String userNo;
    private String phone;
    private String email;
    private String idCard;
    private Byte gender;
    private String grade;
    private String address;
    private Byte status;
    private String userType;
    private String role;
    private Long tenantId;
    private String tenantName;

    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate birthday;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime lastLoginTime;

    private String lastLoginIp;

    private Integer loginCount;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime updateTime;

    private List<Long> roleIds;
    private List<String> roleNames;

    // ========== 教师扩展字段 ==========
    private String subject;
    private Integer baseSalary;
    private Integer hourlyRate;
    private Integer studentCount;
    private Integer courseCount;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime joinTime;
}