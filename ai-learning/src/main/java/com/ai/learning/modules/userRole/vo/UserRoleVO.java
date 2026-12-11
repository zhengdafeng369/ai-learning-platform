package com.ai.learning.modules.userRole.vo;

  import com.fasterxml.jackson.databind.annotation.JsonSerialize;
  import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
  import io.swagger.v3.oas.annotations.media.Schema;
  import lombok.Data;
  import java.time.LocalDateTime;

  @Data
  @Schema(description = "VO")
  public class UserRoleVO {
      @JsonSerialize(using = ToStringSerializer.class)
      private Long userId;
      @JsonSerialize(using = ToStringSerializer.class)
      private Long roleId;
  }