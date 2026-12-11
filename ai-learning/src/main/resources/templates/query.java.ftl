package ${package.Parent}.query;

import com.ai.learning.framework.base.BaseQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "${table.comment!}查询对象")
public class ${entity}Query extends BaseQuery {

<#list table.fields as field>
<#if field.propertyName != "deleted">

    /**
     * ${field.comment!}
     */
    @Schema(description = "${field.comment!}")
    private ${field.propertyType} ${field.propertyName};

</#if>
</#list>

}