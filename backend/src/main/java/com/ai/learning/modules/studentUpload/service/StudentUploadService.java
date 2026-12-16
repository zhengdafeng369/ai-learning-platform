package com.ai.learning.modules.studentUpload.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.ai.learning.modules.studentUpload.entity.StudentUpload;

/**
 * 学生答题卡上传记录 Service
 *
 * <p>目前只有 MyBatis-Plus 的通用 CRUD；状态流转（待批改 0 → 批改中 1 → 已批改 2）与
 * 错误日志回写由调用方直接 updateById 完成，没有封装成方法，也没有幂等保证。
 *
 * @author ph
 * @since 2026-05-17
 */
public interface StudentUploadService extends IService<StudentUpload> {

}