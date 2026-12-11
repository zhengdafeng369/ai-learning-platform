package com.ai.learning.modules.finance.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("t_fee_standard")
public class FeeStandard {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String courseType;
    private String courseName;
    private String priceType;
    private BigDecimal price;
    private String unit;
    private Integer status;
    private Long tenantId;
    @TableLogic
    private Integer deleted;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}