package ${package.Parent}.vo;

  import io.swagger.v3.oas.annotations.media.Schema;
  import lombok.Data;
  import java.time.LocalDateTime;

  @Data
  @Schema(description = "${table.comment!}VO")
  public class ${entity}VO {

  <#list table.fields as field>

      /**
       * ${field.comment!}
       */
      @Schema(description = "${field.comment!}")
      private ${field.propertyType} ${field.propertyName};

  </#list>

  }