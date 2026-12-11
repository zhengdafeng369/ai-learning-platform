package com.ai.learning.modules.auth.service;

import com.ai.learning.framework.exception.BusinessException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Set;

/** Shared rules for newly issued credentials and optional registration fields. */
public final class RegistrationRules {
    private RegistrationRules() {}
    public static final Set<String> SUBJECTS = Set.of("语文", "数学", "英语", "政治", "历史", "地理", "物理", "化学", "生物");
    public static void password(String value) {
        if (value == null || value.isBlank() || value.indexOf(0) >= 0
                || value.codePointCount(0, value.length()) < 12 || value.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new BusinessException("密码至少 12 个字符，且 UTF-8 编码不能超过 72 字节");
    }
    public static String email(String value) {
        if (value == null || value.isBlank()) return null;
        String email = value.strip();
        if (email.length() > 100 || !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))
            throw new BusinessException("邮箱格式不正确");
        return email;
    }
    public static String idCard(String value) {
        if (value == null || value.isBlank()) return null;
        String id = value.strip().toUpperCase(java.util.Locale.ROOT);
        if (id.matches("[1-9][0-9]{16}[0-9X]")) {
            try {
                LocalDate birth = LocalDate.parse(id.substring(6,14), DateTimeFormatter.BASIC_ISO_DATE);
                int[] weights = {7,9,10,5,8,4,2,1,6,3,7,9,10,5,8,4,2};
                int sum = 0;
                for (int i=0; i<weights.length; i++) sum += (id.charAt(i)-'0')*weights[i];
                if (birth.getYear() >= 1800 && !birth.isAfter(LocalDate.now()) && id.charAt(17) == "10X98765432".charAt(sum % 11)) return id;
            } catch (DateTimeParseException ignored) { /* report the same validation error */ }
        }
        throw new BusinessException("身份证号码的出生日期或校验位不正确");
    }
    public static String subject(String value) {
        if (value == null || !SUBJECTS.contains(value)) throw new BusinessException("请选择有效的任教科目");
        return value;
    }
}
