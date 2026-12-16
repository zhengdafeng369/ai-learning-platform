package com.ai.learning.framework.base;

import lombok.Data;

/**
 * 分页查询参数基类：pageNum（从 1 开始）与 pageSize，各模块的 Query 对象继承它。
 * <p>
 * 默认值即兜底值，前端不传时按第 1 页、每页 10 条处理；
 * 需要限制最大页大小时请在具体 Query 上追加校验，避免一次拉取过多数据。
 */
@Data
public class BaseQuery {

    /**
     * 页码
     */
    private Long pageNum = 1L;

    /**
     * 页大小
     */
    private Long pageSize = 10L;
}