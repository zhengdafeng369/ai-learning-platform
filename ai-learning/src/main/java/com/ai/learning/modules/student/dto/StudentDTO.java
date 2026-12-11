package com.ai.learning.modules.student.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import javax.validation.constraints.Email;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;

@Data
@Schema(description = "学生新增/编辑请求")
public class StudentDTO {
    private Long id;
    private Long tenantId;
    @NotBlank(message = "请输入姓名")
    @Size(max = 50)
    private String userName;
    @NotBlank(message = "请输入手机号")
    @Pattern(regexp = "1[3-9][0-9]{9}", message = "手机号格式不正确")
    private String phone;
    @Email(message = "邮箱格式不正确")
    @Size(max = 100)
    private String email;
    private String password;
    private Byte gender;
    private String idCard;
    private String birthday;
    private String address;
    private String grade;
    private Byte status;
}