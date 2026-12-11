package com.ai.learning.modules.studentUpload.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ai.learning.modules.studentUpload.entity.StudentUpload;
import org.apache.ibatis.annotations.Mapper;

/**
 * 学生答题卡上传记录 Mapper
 *
 * @author ph
 * @since 2026-05-17
 */
@Mapper
public interface StudentUploadMapper extends BaseMapper<StudentUpload> {

}