package com.ai.learning.framework.base;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

public class BaseController {

    protected <T> Result<T> success(T data){

        return Result.success(data);
    }

    protected Result<Void> success(){

        return Result.success(null);
    }

    protected <T, V> PageResult<V> pageQuery(BaseMapper<T> mapper,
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

    protected Result<Void> fail(String msg){
        return Result.fail(msg);
    }
}