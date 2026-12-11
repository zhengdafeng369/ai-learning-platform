package com.ai.learning.framework.util;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ai.learning.framework.response.PageResult;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

public class PageUtils {

    /**
     * 通用分页查询
     * @param mapper   MyBatis-Plus Mapper 对象
     * @param pageNum  当前页码
     * @param pageSize 每页条数
     * @param wrapper  查询条件构造器
     * @param converter 实体转 VO 的转换函数
     * @param <T>      实体类型
     * @param <V>      VO类型
     * @return 分页结果
     */
    public static <T, V> PageResult<V> queryPage(BaseMapper<T> mapper,
                                                 Integer pageNum,
                                                 Integer pageSize,
                                                 LambdaQueryWrapper<T> wrapper,
                                                 Function<T, V> converter) {
        Page<T> page = new Page<>(pageNum, pageSize);
        Page<T> result = mapper.selectPage(page, wrapper);
        List<V> voList = result.getRecords().stream()
                .map(converter)
                .collect(Collectors.toList());
        return new PageResult<>(result.getTotal(), voList);
    }

    public static <T, V> PageResult<V> convert(Page<T> page, Function<T, V> converter) {
        PageResult<V> result = new PageResult<>();
        result.setTotal(page.getTotal());
        result.setRecords(page.getRecords().stream().map(converter).collect(Collectors.toList()));
        return result;
    }
}