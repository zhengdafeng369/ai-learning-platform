package com.ai.learning.modules.studentUpload.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.studentUpload.entity.StudentUpload;
import org.apache.ibatis.annotations.Mapper;

/**
 * 学生答题卡上传记录 Mapper
 *
 * <p>只有通用 CRUD；本表继承 BaseEntity，自带 tenant_id 与 deleted，手写 SQL 时必须自行补这两个条件。
 *
 * @author ph
 * @since 2026-05-17
 */
@Mapper
public interface StudentUploadMapper extends BaseMapper<StudentUpload> {

}