package com.ai.learning.modules.examResult.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.examResult.entity.ExamResult;
import com.ai.learning.modules.examResult.dto.ExamResultDTO;
import com.ai.learning.modules.examResult.vo.ExamResultVO;

/**
 * 考试成绩汇总 DTO / 实体 / VO 的 MapStruct 转换器，实现由编译期生成。
 * <p>
 * 只做同名字段拷贝：{@code studentCode} 与 DTO 中的学生标识可能不同名，需要手工赋值；
 * 排名重算与租户隔离也不在本层完成。
 */
@Mapper
public interface ExamResultConvert {

    ExamResultConvert INSTANCE = Mappers.getMapper(ExamResultConvert.class);
    /** DTO 转实体，仅做同名字段拷贝。 */
    ExamResult toEntity(ExamResultDTO dto);
    /** 实体转 VO，仅做同名字段拷贝。 */
    ExamResultVO toVO(ExamResult entity);

}