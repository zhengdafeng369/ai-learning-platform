package com.ai.learning.modules.tenant.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 套餐（容量规格）表 t_package 实体，由平台维护，机构开通机构时作为限额模板使用。
 *
 * <p>各项 *Limit 为 null 表示该项不限；priceMonth / priceYear 为报价，仅作展示，
 * 实际收款发生在 billing 模块；features 为套餐权益的文本描述；status=1 才允许被开通或切换到。
 */
@Data
@TableName("t_package")
public class Package {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 套餐名称，展示给运营与机构 */
    private String packageName;
    /** 套餐编码，用于区分不同规格档位 */
    private String packageCode;
    /** 学生名额上限，null 表示不限 */
    private Integer studentLimit;
    /** 教师名额上限，null 表示不限 */
    private Integer teacherLimit;
    /** 每月 AI 调用次数上限，null 表示不限，按月清零累计 */
    private Integer apiCallLimit;
    /** 试卷图片存储上限（MB），null 表示不限 */
    private Integer storageLimit;
    /** 月付价格（仅展示，不参与扣款） */
    private BigDecimal priceMonth;
    /** 年付价格（仅展示，不参与扣款） */
    private BigDecimal priceYear;
    /** 套餐权益说明文本 */
    private String features;
    /** 状态：1 上架可选用，其他值视为已下架 */
    private Integer status;
    /** 列表排序号，升序展示 */
    private Integer sortOrder;
    private Long tenantId;
    @TableLogic
    private Integer deleted;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}