package com.ai.learning.modules.teacher.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import javax.validation.Valid;
import javax.validation.constraints.DecimalMax;
import javax.validation.constraints.Digits;
import javax.validation.constraints.PositiveOrZero;
import javax.validation.constraints.Email;
import java.math.BigDecimal;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;

@Data
@Schema(description = "教师新增/编辑请求")
public class TeacherDTO {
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
    private Byte status;

    /** 教师扩展信息 */
    @Valid
    private TeacherInfoDTO teacherInfo;

    @Data
    public static class TeacherInfoDTO {
        private String subject;
        @PositiveOrZero(message = "基本工资不能为负数")
        @Digits(integer = 10, fraction = 0, message = "基本工资请输入整数金额，单位为元")
        @DecimalMax(value = "2147483647", message = "基本工资超出允许范围")
        private BigDecimal baseSalary;
    }
}