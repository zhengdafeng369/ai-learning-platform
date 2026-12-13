package com.ai.learning.modules.user.entity;

import com.ai.learning.framework.handler.EncryptTypeHandler;
import com.ai.learning.modules.teacher.entity.TeacherInfo;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ai.learning.framework.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "t_user", autoResultMap = true)
@Schema(description = "用户基础表")
public class User extends BaseEntity {
    private String registrationSource;


    @Schema(description = "用户编号")
    private String userNo;

    @Schema(description = "角色：ADMIN / TEACHER / STUDENT / PARENT")
    private String role;

    @Schema(description = "用户名")
    private String userName;

    @Schema(description = "密码")
    private String password;

    @Schema(description = "性别 0未知 1男 2女")
    private Byte gender;

    @Schema(description = "生日")
    private LocalDate birthday;

    @TableField(typeHandler = EncryptTypeHandler.class)
    @Schema(description = "身份证号")
    private String idCard;

    @Schema(description = "手机号")
    private String phone;

    @Schema(description = "年级")
    private String grade;

    @Schema(description = "地址")
    private String address;

    @Schema(description = "邮箱")
    private String email;

    @Schema(description = "状态 0禁用 1正常")
    private Byte status;

    @TableField("user_type")
    @Schema(description = "用户类型: SAAS_ADMIN / INSTITUTION / INDEPENDENT")
    private String userType;

    @Schema(description = "最后登录时间")
    private LocalDateTime lastLoginTime;

    @Schema(description = "最后登录IP")
    private String lastLoginIp;

    @Schema(description = "登录次数")
    private Integer loginCount;

    @Schema(description = "备注")
    private String remark;

    @TableField(exist = false)
    private TeacherInfo teacherInfo;
}