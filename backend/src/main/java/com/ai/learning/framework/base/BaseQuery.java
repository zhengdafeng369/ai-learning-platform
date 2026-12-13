package com.ai.learning.framework.base;

import lombok.Data;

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