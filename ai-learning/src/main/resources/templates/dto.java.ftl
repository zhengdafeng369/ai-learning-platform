package ${package.Parent}.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "${table.comment!}DTO")
public class ${entity}DTO {

<#list table.fields as field>
<#if field.propertyName != "id"
&& field.propertyName != "createTime"
&& field.propertyName != "updateTime"
&& field.propertyName != "deleted"
&& field.propertyName != "tenantId">

    /**
     * ${field.comment!}
     */
    @Schema(description = "${field.comment!}")
    private ${field.propertyType} ${field.propertyName};

</#if>
</#list>

}