package com.ai.learning.modules.studentUpload.service.impl;

import com.ai.learning.modules.studentUpload.entity.StudentUpload;
import com.ai.learning.modules.studentUpload.mapper.StudentUploadMapper;
import com.ai.learning.modules.studentUpload.service.StudentUploadService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 学生答题卡上传记录 服务实现类：仅委托 MyBatis-Plus 通用 CRUD，没有状态机与事务逻辑。
 * </p>
 *
 * @author ph
 * @since 2026-05-17
 */
@Service
public class StudentUploadServiceImpl extends ServiceImpl<StudentUploadMapper, StudentUpload> implements StudentUploadService {

}
