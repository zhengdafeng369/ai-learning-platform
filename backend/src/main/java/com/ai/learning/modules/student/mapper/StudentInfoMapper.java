package com.ai.learning.modules.student.mapper;

import com.ai.learning.modules.student.entity.StudentInfo;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 学生扩展档案 Mapper，仅有 BaseMapper 的通用能力；按 user_id 查询时需自行加 deleted=0 条件
 * （MyBatis-Plus 的逻辑删除会代处理，手写 SQL 不会）。
 */
@Mapper
public interface StudentInfoMapper extends BaseMapper<StudentInfo> {
}