package com.ai.learning.framework.base;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.framework.response.Result;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 控制器基类：给子类提供统一的成功/失败响应封装与分页查询工具。
 * <p>
 * 只做返回值包装与单表分页，不处理租户过滤与权限，这两件事分别由过滤器与 Service 负责；
 * 需要多表关联或自定义排序时不要硬套 {@link #pageQuery}，直接在 Service/Mapper 中写查询。
 */
public class BaseController {

    /**
     * 包装成功响应。
     *
     * @param data 业务数据
     * @return 成功响应
     */
    protected <T> Result<T> success(T data){

        return Result.success(data);
    }

    /**
     * 无数据体的成功响应，适用于新增、更新、删除等只需表达结果的接口。
     *
     * @return data 为 null 的成功响应
     */
    protected Result<Void> success(){

        return Result.success(null);
    }

    /**
     * 单表分页查询并把实体批量转换为 VO。
     * <p>
     * 分页与总数由 MyBatis-Plus 分页插件完成，调用方必须自行在 wrapper 中限定租户与逻辑删除以外的业务条件。
     *
     * @param mapper    实体对应的 Mapper
     * @param pageNum   页码，从 1 开始
     * @param pageSize  每页条数
     * @param wrapper   查询条件
     * @param converter 实体到 VO 的转换函数
     * @return 含总数与当前页数据的分页结果
     */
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

    /**
     * 包装失败响应，固定 code=500；需要区分状态码时请改用全局异常或 {@code Result.error}。
     *
     * @param msg 错误说明
     * @return 失败响应
     */
    protected Result<Void> fail(String msg){
        return Result.fail(msg);
    }
}