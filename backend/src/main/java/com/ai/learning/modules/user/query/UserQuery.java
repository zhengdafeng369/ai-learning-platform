package com.ai.learning.modules.user.query;

import com.ai.learning.framework.base.BaseQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 早期的用户查询对象，继承 BaseQuery 的分页参数。
 *
 * <p>字段多于实体（username/nickname/realName/orgId 等在 t_user 上并无对应列），当前未被引用；
 * 新增列表查询请使用 {@link com.ai.learning.modules.user.dto.UserQueryDTO}，不要在本类上加条件。
 */
@Data
@Schema(description = "用户基础表查询对象")
public class UserQuery extends BaseQuery {


    /**
     * 用户ID
     */
    @Schema(description = "用户ID")
    private Long id;


    /**
     * 用户编号
     */
    @Schema(description = "用户编号")
    private String userNo;


    /**
     * 登录账号
     */
    @Schema(description = "登录账号")
    private String username;


    /**
     * 密码
     */
    @Schema(description = "密码")
    private String password;


    /**
     * 昵称
     */
    @Schema(description = "昵称")
    private String nickname;


    /**
     * 真实姓名
     */
    @Schema(description = "真实姓名")
    private String realName;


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
     * 用户类型:1、学生 2、家长 3、老师 4、机构管理员 5、超级管理员 6、销售人员
     */
    @Schema(description = "用户类型:1、学生 2、家长 3、老师 4、机构管理员 5、超级管理员 6、销售人员")
    private String userType;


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
     * 
     */
    @Schema(description = "")
    private LocalDateTime createTime;


    /**
     * 更新人
     */
    @Schema(description = "更新人")
    private Long updateBy;


    /**
     * 
     */
    @Schema(description = "")
    private LocalDateTime updateTime;


}