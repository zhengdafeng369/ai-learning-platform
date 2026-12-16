package com.ai.learning.modules.auth.service;

import com.ai.learning.framework.exception.BusinessException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Set;

/** Shared rules for newly issued credentials and optional registration fields. */
/**
 * 注册/改密时的统一校验规则，注册、机构开通、平台重置密码、找回密码都复用这里的判断，
 * 避免各入口规则不一致。
 */
public final class RegistrationRules {
    private RegistrationRules() {}
    public static final Set<String> SUBJECTS = Set.of("语文", "数学", "英语", "政治", "历史", "地理", "物理", "化学", "生物");
    /**
     * 密码规则：非空、不含 NUL，至少 12 个字符（按码点算，中文算 1 个），
     * 且 UTF-8 编码不超过 72 字节（BCrypt 的输入上限，超出会被静默截断）。
     *
     * @throws BusinessException 不满足上述任一条件
     */
    public static void password(String value) {
        if (value == null || value.isBlank() || value.indexOf(0) >= 0
                || value.codePointCount(0, value.length()) < 12 || value.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new BusinessException("密码至少 12 个字符，且 UTF-8 编码不能超过 72 字节");
    }
    /**
     * 邮箱校验：空白视为未填写返回 null，否则必须形如 a@b.c 且不超过 100 字符。
     *
     * @throws BusinessException 格式不正确
     */
    public static String email(String value) {
        if (value == null || value.isBlank()) return null;
        String email = value.strip();
        if (email.length() > 100 || !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))
            throw new BusinessException("邮箱格式不正确");
        return email;
    }
    /**
     * 身份证校验：空白返回 null；否则必须是 18 位、出生日期合法（不早于 1800 年、不晚于今天）且校验位正确。
     * 返回值为去掉首尾空白并转大写的规范形式，调用方可直接入库。
     *
     * @throws BusinessException 出生日期或校验位不正确
     */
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
    /**
     * 任教科目校验，必须是 {@link #SUBJECTS} 中的九科之一。
     *
     * @throws BusinessException 科目为空或不在允许集合内
     */
    public static String subject(String value) {
        if (value == null || !SUBJECTS.contains(value)) throw new BusinessException("请选择有效的任教科目");
        return value;
    }
}
