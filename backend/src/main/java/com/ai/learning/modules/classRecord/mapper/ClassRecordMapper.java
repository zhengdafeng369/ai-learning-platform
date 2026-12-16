package com.ai.learning.modules.classRecord.mapper;

import com.ai.learning.modules.classRecord.entity.ClassRecord;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 上课记录的数据访问层，仅使用 MyBatis-Plus 基础 CRUD。
 *
 * <p>按课次批量查询、出勤统计等跨表逻辑写在 Service 与课程模块的 SQL 中，
 * 这里不扩展自定义方法，保持简单。</p>
 */
@Mapper
public interface ClassRecordMapper extends BaseMapper<ClassRecord> {
}