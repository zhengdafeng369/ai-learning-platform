package com.ai.learning.modules.student.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import java.time.LocalDateTime;

/**
 * 学生信息响应对象；id 以字符串序列化避免前端精度丢失。
 *
 * <p>idCard、birthday、address 属于敏感字段，只有机构管理员/平台管理员能拿到值，
 * 教师视角下这些字段为 null（由服务端按可见范围填充）。
 */
@Data
public class StudentVO {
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
    private String grade;
    private Integer status;
    /** 是否允许该学生登录学生端（C 开关，默认关闭） */
    private boolean studentAccessEnabled;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime joinTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime lastLoginTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;
}