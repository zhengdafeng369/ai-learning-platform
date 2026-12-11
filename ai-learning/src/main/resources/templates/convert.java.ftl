package ${package.Parent}.convert;

import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;
import ${package.Entity}.${entity};
import ${package.Parent}.dto.${entity}DTO;
import ${package.Parent}.vo.${entity}VO;

@Mapper
public interface ${entity}Convert {

    ${entity}Convert INSTANCE = Mappers.getMapper(${entity}Convert.class);
    ${entity} toEntity(${entity}DTO dto);
    ${entity}VO toVO(${entity} entity);

}