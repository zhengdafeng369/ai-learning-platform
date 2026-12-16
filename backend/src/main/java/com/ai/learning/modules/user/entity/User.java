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

/**
 * 统一账号表 t_user，机构管理员、教师、学生、家长共用一张表，靠 role + userType 区分。
 *
 * <p>租户隔离：tenant_id 指向所属机构（继承自 BaseEntity）；独立用户没有真实机构，tenantId 用自身 ID 占位，
 * SAAS_ADMIN 用 0；因此所有按 tenant_id 的过滤对三类账号都成立。
 * role 只存归一后的 ADMIN / TEACHER / STUDENT / PARENT，机构用户与独立用户的区别看 userType。
 * 证件号走 EncryptTypeHandler 加密落库，不要在日志或接口里直接输出原始值。
 * deleted 为逻辑删除标记，账号停用请改 status（0 禁用 1 正常），不要用删除代替停用。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "t_user", autoResultMap = true)
@Schema(description = "用户基础表")
public class User extends BaseEntity {
    /** 账号创建来源（登录页自助注册、平台代建、机构代建、入驻申请通过），取值见 RegistrationSource */
    private String registrationSource;


    @Schema(description = "用户编号")
    private String userNo;

    @Schema(description = "角色：ADMIN / TEACHER / STUDENT / PARENT")
    private String role;

    @Schema(description = "用户名")
    private String userName;

    /** BCrypt 哈希；入库前必须已加密，禁止存明文 */
    @Schema(description = "密码")
    private String password;

    @Schema(description = "性别 0未知 1男 2女")
    private Byte gender;

    @Schema(description = "生日")
    private LocalDate birthday;

    /** 身份证号，落库加密（EncryptTypeHandler），日志与响应体需脱敏 */
    @TableField(typeHandler = EncryptTypeHandler.class)
    @Schema(description = "身份证号")
    private String idCard;

    @Schema(description = "手机号")
    private String phone;

    /** 学生年级，取值为 12 个「学段+年级」组合值（小学一年级…高中三年级），旧写法由 GradeCatalog 归一 */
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