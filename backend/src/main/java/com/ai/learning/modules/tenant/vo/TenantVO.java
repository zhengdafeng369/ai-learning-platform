package com.ai.learning.modules.tenant.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 租户（机构）响应对象
 *
 * @author system
 * @since 2026-06-15
 */
@Data
@Schema(description = "租户响应对象")
public class TenantVO {
    private String registrationSource;


    // ========== 基本信息 ==========

    @Schema(description = "租户ID")
    private Long id;

    private com.ai.learning.modules.billing.CooperationService.Setting cooperation;

    @Schema(description = "租户名称")
    private String tenantName;

    @Schema(description = "租户编码")
    private String tenantCode;

    @Schema(description = "联系人")
    private String contactName;

    @Schema(description = "联系电话")
    private String contactPhone;

    @Schema(description = "联系邮箱")
    private String contactEmail;

    @Schema(description = "地址")
    private String address;

    @Schema(description = "省份")
    private String province;

    @Schema(description = "城市")
    private String city;

    @Schema(description = "区县")
    private String district;

    @Schema(description = "Logo地址")
    private String logoUrl;

    // ========== 套餐信息 ==========

    @Schema(description = "套餐ID")
    private Long packageId;

    @Schema(description = "套餐名称")
    private String packageName;

    @Schema(description = "学生数量上限")
    private Integer studentLimit;

    @Schema(description = "当前学生数量")
    private Integer studentCount;

    @Schema(description = "是否允许该机构学生登录学生端（B 开关，默认关闭）")
    private boolean studentAccessEnabled;

    @Schema(description = "教师数量上限")
    private Integer teacherLimit;

    @Schema(description = "当前教师数量")
    private Integer teacherCount;

    @Schema(description = "API月调用上限")
    private Integer apiCallLimit;

    @Schema(description = "本月已用API次数")
    private Integer apiCallUsed;

    @Schema(description = "存储空间上限(MB)")
    private Integer storageLimit;

    @Schema(description = "已使用存储空间(MB)")
    private Integer storageUsed;

    // ========== 状态信息 ==========

    @Schema(description = "状态：1-正常，0-禁用，2-到期")
    private Byte status;

    @Schema(description = "状态描述")
    private String statusDesc;

    @Schema(description = "到期时间")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime expireTime;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "创建时间")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;

    @Schema(description = "更新时间")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime updateTime;

    /**
     * 获取状态的中文描述
     */
    public String getStatusDesc() {
        if (status == null) {
            return "未知";
        }
        switch (status) {
            case 1:
                return "正常";
            case 0:
                return "已禁用";
            case 2:
                return "已到期";
            default:
                return "未知";
        }
    }
}