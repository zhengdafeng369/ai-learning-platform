package com.ai.learning.modules.practice.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import com.ai.learning.modules.practice.entity.Practice;
import com.ai.learning.modules.practice.dto.PracticeDTO;
import com.ai.learning.modules.practice.vo.PracticeVO;

/**
 * Practice 与 DTO/VO 的 MapStruct 转换器，实现类在编译期生成，统一通过 INSTANCE 使用。
 *
 * <p>只做同名字段拷贝：DTO 里的 paperFilePaths/answerFilePaths 在实体中不存在（图片落在 t_practice_image），
 * 转换后这两个字段会丢失；id、租户、状态、时间戳也不会被填充，需由服务层补。</p>
 */
@Mapper
public interface PracticeConvert {

    PracticeConvert INSTANCE = Mappers.getMapper(PracticeConvert.class);

    /**
     * DTO 转实体，未声明字段保持 null；不会生成图片明细。
     */
    Practice toEntity(PracticeDTO dto);

    /**
     * 实体转展示对象，派生字段（studentName、manageable、similarWritten、onlineReference）不会填充。
     */
    PracticeVO toVO(Practice entity);

}