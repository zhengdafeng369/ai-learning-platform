package com.ai.learning.modules.question.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.question.entity.Question;
import com.ai.learning.modules.question.dto.QuestionDTO;
import com.ai.learning.modules.question.vo.QuestionVO;

/**
 * Question 与 DTO/VO 之间的 MapStruct 转换器，由编译期生成实现，通过 INSTANCE 单例使用。
 *
 * <p>只做同名字段浅拷贝：answer → correctAnswer 这类改名需要手工赋值，不要依赖本转换器；
 * 转换结果不带租户、软删除与识别状态，落库前必须由服务层补齐。</p>
 */
@Mapper
public interface QuestionConvert {

    QuestionConvert INSTANCE = Mappers.getMapper(QuestionConvert.class);

    /**
     * DTO 转实体，仅填充 DTO 中声明的字段，其余字段为 null（含 id、租户、时间戳）。
     */
    Question toEntity(QuestionDTO dto);

    /**
     * 实体转展示对象，仅做同名字段映射；correctAnswer、typeName、识别状态等派生字段不会被填充。
     */
    QuestionVO toVO(Question entity);

}