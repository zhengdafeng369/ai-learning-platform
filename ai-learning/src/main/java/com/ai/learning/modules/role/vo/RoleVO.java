package com.ai.learning.modules.role.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@Schema(description = "角色视图对象")
public class RoleVO {
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;
    private String roleName;
    private String roleCode;
    private Byte status;
    private String remark;
    private LocalDateTime createTime;
}