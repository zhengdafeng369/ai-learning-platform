package com.ai.learning.modules.practice.mapper;

import com.ai.learning.modules.practice.entity.ReportAccessCode;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 家长报告访问码 Mapper，仅通用 CRUD。
 *
 * <p>注意：家长端凭 6 位码免登录访问，此时没有登录租户上下文，按 code 查询会受租户拦截器影响而查不到数据；
 * 相关查询必须走明确绕过拦截器或校验 tenant_id 的方式，不能直接依赖默认条件。</p>
 */
@Mapper
public interface ReportAccessCodeMapper extends BaseMapper<ReportAccessCode> {
}
