package com.ai.learning.modules.teacher.mapper;

import com.ai.learning.modules.teacher.entity.TeacherInfo;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 教师档案的数据访问层，仅使用 MyBatis-Plus 基础 CRUD。
 *
 * <p>按学科筛选、学生数与课时统计等聚合查询走 JdbcTemplate 在 Service 中完成，
 * 本接口不承担复杂查询。</p>
 */
@Mapper
public interface TeacherInfoMapper extends BaseMapper<TeacherInfo> {
}