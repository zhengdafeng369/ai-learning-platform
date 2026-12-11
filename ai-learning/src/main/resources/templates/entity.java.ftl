package ${package.Entity};

<#list table.importPackages as pkg>
import ${pkg};
</#list>

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ai.learning.framework.base.BaseEntity;

/**
 * ${table.comment!}
 *
 * @author ${author}
 * @since ${date}
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("${table.name}")
@Schema(description = "${table.comment!}")
public class ${entity} extends BaseEntity {

<#list table.fields as field>

    /**
     * ${field.comment!}
     */
    @Schema(description = "${field.comment!}")
    private ${field.propertyType} ${field.propertyName};

</#list>

}