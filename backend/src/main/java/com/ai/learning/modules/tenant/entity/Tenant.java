package com.ai.learning.modules.tenant.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 机构（租户）主表 t_tenant 实体，是整套数据隔离的根：业务表都带 tenant_id 指向这里。
 *
 * <p>studentLimit / teacherLimit / apiCallLimit / storageLimit 是开通或改套餐时从 t_package
 * 拷贝下来的快照，运行时只读这些字段判定额度，不再回查套餐；为 null 表示不限。
 * status：1 正常、0 平台禁用、2 到期；deleted 为逻辑删除标记。
 */
@Data
@TableName("t_tenant")
public class Tenant {
    /** 机构注册来源（平台代建、入驻申请通过、登录页自助注册等），取值见 auth 模块的 RegistrationSource */
    private String registrationSource;


    @TableId(type = IdType.AUTO)
    private Long id;

    /** 机构名称 */
    private String tenantName;

    /** 机构唯一编码（用于登录识别、URL标识等） */
    private String tenantCode;

    /** 联系人姓名 */
    private String contactName;

    /** 联系人电话 */
    private String contactPhone;

    /** 联系人邮箱 */
    private String contactEmail;

    /** 机构地址 */
    private String address;

    /** 省份 */
    private String province;

    /** 城市 */
    private String city;

    /** 区县 */
    private String district;

    /** 机构Logo URL */
    private String logoUrl;

    // ==================== 套餐相关 ====================

    /** 当前套餐ID，关联t_package表 */
    private Long packageId;

    /** 学生数量上限 */
    private Integer studentLimit;

    /** 教师数量上限 */
    private Integer teacherLimit;

    /** 每月API调用上限 */
    private Integer apiCallLimit;

    /** 本月已用API次数（定时任务每月1日清零） */
    private Integer apiCallUsed;

    /** 存储空间上限(MB) */
    private Integer storageLimit;

    // ==================== 状态相关 ====================

    /** 状态：1-正常，0-禁用，2-到期 */
    private Byte status;

    /** 套餐到期时间 */
    private LocalDateTime expireTime;

    /** 备注 */
    private String remark;

    // ==================== 审计字段 ====================

    @TableLogic
    private Boolean deleted;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    private Long createBy;

    private Long updateBy;
}