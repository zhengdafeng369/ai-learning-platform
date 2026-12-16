package com.ai.learning.modules.userRole.vo;

  import com.fasterxml.jackson.databind.annotation.JsonSerialize;
  import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
  import io.swagger.v3.oas.annotations.media.Schema;
  import lombok.Data;
  import java.time.LocalDateTime;

  /**
   * 用户-角色关联的响应对象；两个 ID 都以字符串序列化，避免前端长整型精度丢失。
   * 当前未被业务引用。
   */
  @Data
  @Schema(description = "VO")
  public class UserRoleVO {
      @JsonSerialize(using = ToStringSerializer.class)
      private Long userId;
      @JsonSerialize(using = ToStringSerializer.class)
      private Long roleId;
  }