package com.ai.learning.modules.tenant.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("t_package")
public class Package {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String packageName;
    private String packageCode;
    private Integer studentLimit;
    private Integer teacherLimit;
    private Integer apiCallLimit;
    private Integer storageLimit;
    private BigDecimal priceMonth;
    private BigDecimal priceYear;
    private String features;
    private Integer status;
    private Integer sortOrder;
    private Long tenantId;
    @TableLogic
    private Integer deleted;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}