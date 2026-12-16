package com.ai.learning.modules.examActivity.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.examActivity.entity.ExamActivity;
import com.ai.learning.modules.examActivity.dto.ExamActivityDTO;
import com.ai.learning.modules.examActivity.vo.ExamActivityVO;

/**
 * 考试活动 DTO / 实体 / VO 的 MapStruct 转换器，实现由编译期生成。
 * <p>
 * 只做同名字段拷贝，不校验状态流转，也不设置租户与逻辑删除字段，这些需在服务层处理。
 */
@Mapper
public interface ExamActivityConvert {

    ExamActivityConvert INSTANCE = Mappers.getMapper(ExamActivityConvert.class);
    /** DTO 转实体，仅做同名字段拷贝。 */
    ExamActivity toEntity(ExamActivityDTO dto);
    /** 实体转 VO，仅做同名字段拷贝。 */
    ExamActivityVO toVO(ExamActivity entity);

}