package com.ai.learning.framework.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * MyBatis-Plus 审计字段自动填充：新增时写入 createTime 与 updateTime，更新时刷新 updateTime。
 * <p>
 * 只对 {@code BaseEntity} 上标注了 {@code FieldFill.INSERT/INSERT_UPDATE} 的字段生效，
 * 因此业务代码无需（也不应）手动赋值；批量脚本或原生 SQL 不经过这里，需要自行写入时间。
 */
@Component
public class MyMetaObjectHandler implements MetaObjectHandler {

    /**
     * 新增时补充创建时间与更新时间。
     */
    @Override
    public void insertFill(MetaObject metaObject) {

        this.strictInsertFill(metaObject,
                "createTime",
                LocalDateTime.class,
                LocalDateTime.now());

        this.strictInsertFill(metaObject,
                "updateTime",
                LocalDateTime.class,
                LocalDateTime.now());
    }

    /**
     * 更新时刷新更新时间；createTime 保持首次写入的值不变。
     */
    @Override
    public void updateFill(MetaObject metaObject) {

        this.strictUpdateFill(metaObject,
                "updateTime",
                LocalDateTime.class,
                LocalDateTime.now());
    }
}
