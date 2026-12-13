package com.ai.learning.modules.user.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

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