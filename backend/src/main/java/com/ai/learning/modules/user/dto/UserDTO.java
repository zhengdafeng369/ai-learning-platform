package com.ai.learning.modules.user.dto;

import com.ai.learning.modules.teacher.entity.TeacherInfo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 平台管理员新增/编辑用户的入参：账号基础信息 + 角色 ID 列表，教师可带一份扩展信息。
 *
 * <p>更新时 tenantId 会被服务层清空（不允许通过改用户跨机构搬人）；password 允许不填，
 * 填了才加密覆盖。role 与 roleIds 是两套机制：role 决定数据归属与权限判定，roleIds 只是附加的角色关联。
 */
@Data
@Schema(description = "用户基础表DTO")
public class UserDTO {


    @Schema(description = "用户ID")
    private Long id;
    private Long tenantId;

    /**
     * 用户编号
     */
    @Schema(description = "用户编号")
    private String userNo;

    @Schema(description = "角色：ADMIN / TEACHER / STUDENT / PARENT")
    private String role;
    /**
     * 登录账号
     */
    @Schema(description = "登录账号")
    private String userName;


    /**
     * 密码
     */
    @Schema(description = "密码")
    private String password;


    /**
     * 家庭地址
     */
    @Schema(description = "家庭地址")
    private String address;


    /**
     * 身份证号
     */
    @Schema(description = "身份证号")
    private String idCard;


    /**
     * 性别 0、未知 1、男 2、女
     */
    @Schema(description = "性别 0、未知 1、男 2、女")
    private Byte gender;


    /**
     * 生日
     */
    @Schema(description = "生日")
    private LocalDate birthday;


    /**
     * 手机号
     */
    @Schema(description = "手机号")
    private String phone;


    /**
     * 邮箱
     */
    @Schema(description = "邮箱")
    private String email;


    /**
     * 国家区号
     */
    @Schema(description = "国家区号")
    private String countryCode;


    /**
     * 状态 0、禁用 1、正常
     */
    @Schema(description = "状态 0、禁用 1、正常")
    private Byte status;


    /**
     * 用户类型: STUDENT, PARENT, TEACHER, ORG_ADMIN, SUPER_ADMIN, SALES
     */
    private String userType;


    private List<Long> roleIds;

    /**
     * 所属机构ID
     */
    @Schema(description = "所属机构ID")
    private Long orgId;


    /**
     * 最后登录时间
     */
    @Schema(description = "最后登录时间")
    private LocalDateTime lastLoginTime;


    /**
     * 最后登录IP
     */
    @Schema(description = "最后登录IP")
    private String lastLoginIp;


    /**
     * 登录次数
     */
    @Schema(description = "登录次数")
    private Integer loginCount;


    /**
     * 备注
     */
    @Schema(description = "备注")
    private String remark;


    /**
     * 创建人
     */
    @Schema(description = "创建人")
    private Long createBy;


    /**
     * 更新人
     */
    @Schema(description = "更新人")
    private Long updateBy;
    
    @Schema(description = "教师扩展信息（仅教师类型时需要）")
    private TeacherInfo teacherInfo;

}