package com.ai.learning.framework.base;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 实体基类：统一主键、租户、审计时间与逻辑删除字段。
 * <p>
 * createTime/updateTime 由 {@code MyMetaObjectHandler} 自动填充，业务代码不要手动赋值；
 * deleted 为逻辑删除标记，删除走 UPDATE 而非物理删除，所有查询默认自动排除已删除数据；
 * tenantId 是租户隔离的依据，写入时必须与当前登录用户所属机构一致，超管跨租户查询需显式处理。
 *
 * @see com.ai.learning.framework.config.MyMetaObjectHandler
 */
@Data
public class BaseEntity implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    private Boolean deleted;
}