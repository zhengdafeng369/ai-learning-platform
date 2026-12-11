package com.ai.learning.modules.teacher.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import java.time.LocalDateTime;

@Data
public class TeacherVO {
    private String registrationSource;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;
    private String userNo;
    private String userName;
    private String phone;
    private String email;
    private Integer gender;
    private String idCard;
    private String birthday;
    private String address;
    private String subject;
    private Integer baseSalary;
    private Integer studentCount;
    private Integer courseCount;
    private long totalLessons;
    private long monthlyLessons;
    private Integer status;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime joinTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime lastLoginTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;
}