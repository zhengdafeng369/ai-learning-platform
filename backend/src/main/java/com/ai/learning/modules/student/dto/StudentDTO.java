package com.ai.learning.modules.student.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import javax.validation.constraints.Email;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;

/**
 * 学生新增/编辑表单，新增与编辑共用：id 为空表示新增，非空表示编辑。
 *
 * <p>password 只在新增时生效（会按注册密码规则校验后加密）；birthday 为 yyyy-MM-dd 字符串；
 * grade 允许旧写法，服务端会经 GradeCatalog 归一为组合值；tenantId 仅平台管理员可指定，
 * 机构内调用会被强制改成本机构。
 */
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