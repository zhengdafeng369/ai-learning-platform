package com.ai.learning.modules.auth.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.common.GradeCatalog;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.billing.CooperationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class AccountRecovery {
    private static final Set<String> SELF_SERVICE_ROLES = Set.of("INDEPENDENT_STUDENT", "INDEPENDENT_TEACHER");
    private static final String BAD_CODE = "验证码无效或已过期，请重新获取";
    private final AuthService auth;
    private final PhoneChallenges phones;
    private final CooperationService cooperation;
    private final AuthLimits limits;
    private final JdbcTemplate db;
    private final PasswordEncoder encoder;
    private final ThreadPoolExecutor delivery = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32));
    public record Registration(String userName, String phone, String password, String role, String smsCode, String inviteCode,
                               String email, String idCard, String subject, Byte gender, LocalDate birthday,
                               String grade, String address) {
        public Registration(String userName, String phone, String password, String role, String smsCode, String inviteCode) {
            this(userName, phone, password, role, smsCode, inviteCode, null, null, null);
        }

        public Registration(String userName, String phone, String password, String role, String smsCode, String inviteCode,
                            String email, String idCard, String subject) {
            this(userName, phone, password, role, smsCode, inviteCode, email, idCard, subject, null, null, null, null);
        }
    }
    private record Account(long id, String hash, String phone, boolean phoneVerified) {}

    @Transactional
    public void register(Registration form, String ip) {
        limits.check("register-submit-ip", ip, 25, 600);
        String name = form.userName() == null ? "" : form.userName().strip();
        if (name.isBlank() || name.length() > 64) throw new BusinessException("请输入姓名，最多 64 个字符");
        String phone = LoginPhone.require(form.phone());
        if (form.role() == null || !SELF_SERVICE_ROLES.contains(form.role())) throw new BusinessException("请选择独立学生或独立教师");
        String invite = form.inviteCode() == null ? "" : form.inviteCode().strip();
        if (!invite.isEmpty() && !"INDEPENDENT_STUDENT".equals(form.role()))
            throw new BusinessException("机构邀请码仅用于学生注册");
        if (!invite.isEmpty()) cooperation.studentInvite(invite, false);
        RegistrationRules.password(form.password());
        String email = RegistrationRules.email(form.email());
        String idCard = RegistrationRules.idCard(form.idCard());
        boolean student = "INDEPENDENT_STUDENT".equals(form.role());
        String subject = student ? null : RegistrationRules.subject(form.subject());
        String grade = student ? GradeCatalog.normalize(optionalText(form.grade(), 50, "年级")) : null;
        if (student && grade == null) throw new BusinessException("请选择年级");
        if (grade != null && !GradeCatalog.GRADES.contains(grade)) throw new BusinessException("请选择有效的年级");
        String address = optionalText(form.address(), 255, "地址");
        Byte gender = form.gender();
        if (gender != null && (gender < 0 || gender > 2)) throw new BusinessException("请选择有效的性别");
        LocalDate birthday = form.birthday();
        if (birthday != null && (birthday.getYear() < 1800 || birthday.isAfter(LocalDate.now())))
            throw new BusinessException("出生日期无效");
        if (idCard != null) {
            LocalDate cardBirthday = LocalDate.parse(idCard.substring(6, 14), DateTimeFormatter.BASIC_ISO_DATE);
            byte cardGender = (byte) (idCard.charAt(16) % 2 == 0 ? 2 : 1);
            if (birthday != null && !birthday.equals(cardBirthday))
                throw new BusinessException("出生日期与身份证号不一致");
            if (gender != null && gender != 0 && gender != cardGender)
                throw new BusinessException("性别与身份证号不一致");
            birthday = cardBirthday;
            if (gender == null || gender == 0) gender = cardGender;
        }
        var verifiedAt = phones.verifyRegistration(phone, "register", form.smsCode());
        var institution = invite.isEmpty() ? null : cooperation.studentInvite(invite, true);
        boolean enroll = institution != null && institution.enrollment();
        User user = new User();
        user.setUserName(name);
        user.setPhone(phone);
        user.setEmail(email);
        user.setIdCard(idCard);
        user.setGender(gender);
        user.setBirthday(birthday);
        user.setGrade(grade);
        user.setAddress(address);
        user.setPassword(form.password());
        user.setRole(enroll ? "STUDENT" : form.role());
        if (enroll) user.setTenantId(institution.tenant());
        try {
            auth.register(user);
            if (verifiedAt != null)
                db.update("UPDATE t_user SET phone_verified_at = ? WHERE id = ?", verifiedAt, user.getId());
            if (student) {
                db.update("""
                        INSERT INTO t_student_info (user_id, tenant_id, grade, address, join_time, deleted)
                        VALUES (?, ?, ?, ?, NOW(), 0)
                        """, user.getId(), user.getTenantId(), grade, address);
                if (institution != null && !enroll)
                    cooperation.registerStudentReferral(user.getId(), institution.tenant());
            } else {
                db.update("INSERT INTO t_teacher_info (user_id,tenant_id,subject,deleted) VALUES (?,?,?,0)",
                        user.getId(), user.getTenantId(), subject);
            }
        } catch (DuplicateKeyException e) {
            throw new BusinessException("无法使用所填资料注册，请核对后重试");
        }
    }

    private static String optionalText(String value, int max, String label) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.strip();
        if (trimmed.length() > max) throw new BusinessException(label + "最多 " + max + " 个字符");
        return trimmed;
    }

    public void sendResetSms(String mobile, String ip) {
        String phone = LoginPhone.require(mobile);
        phones.reserve(phone, ip);
        queue(() -> {
            Account account = findAccount("u.phone = ?", phone);
            if (account != null && (!phones.requiresSms() || account.phoneVerified())) phones.deliver(phone, resetSmsScope(account));
        });
    }

    @Transactional
    public void resetSms(String mobile, String code, String password, String ip) {
        phones.requireAvailable();
        limits.check("sms-reset-submit", ip, 30, 600);
        String phone = LoginPhone.require(mobile);
        validatePassword(password);
        Account account = findAccount("u.phone = ?", phone);
        boolean smsRequired = phones.requiresSms();
        if (account == null || (smsRequired && !account.phoneVerified())) throw new BusinessException(BAD_CODE);
        phones.verify(phone, resetSmsScope(account), code);
        int changed = db.update("""
                UPDATE t_user SET password = ?
                WHERE id = ? AND phone = ? AND (? = FALSE OR phone_verified_at IS NOT NULL) AND BINARY password = ?
                  AND status = 1 AND deleted = 0
                """, encoder.encode(password), account.id(), phone, smsRequired, account.hash());
        if (changed != 1) throw new BusinessException(BAD_CODE);
    }

    public boolean phoneVerified(long user) {
        Account account = findAccount("u.id = ?", user);
        return account != null && account.phoneVerified();
    }

    public void sendPhoneBinding(long user, String mobile, String password, String ip) {
        phones.requireAvailable();
        String phone = LoginPhone.require(mobile);
        Account account = proveAccount(user, password, ip);
        phones.send(phone, phoneBindingScope(account), ip);
    }

    @Transactional
    public void bindPhone(long user, String mobile, String password, String code, String ip) {
        phones.requireAvailable();
        String phone = LoginPhone.require(mobile);
        Account account = proveAccount(user, password, ip);
        var verifiedAt = phones.verify(phone, phoneBindingScope(account), code);
        try {
            int changed = db.update("""
                    UPDATE t_user SET phone_verified_at = COALESCE(?, IF(phone <=> ?, phone_verified_at, NULL)), phone = ?
                    WHERE id = ? AND phone <=> ? AND BINARY password = ? AND status = 1 AND deleted = 0
                    """, verifiedAt, phone, phone, user, account.phone(), account.hash());
            if (changed != 1) throw new BusinessException(BAD_CODE);
        } catch (DuplicateKeyException e) {
            throw new BusinessException("该手机号已被使用");
        }
    }

    private String resetSmsScope(Account account) {
        return "reset-sms:" + account.id() + ":" + account.hash();
    }

    private String phoneBindingScope(Account account) {
        return "bind-phone:" + account.id() + ":" + account.phone() + ":" + account.hash();
    }

    private Account proveAccount(long user, String password, String ip) {
        limits.check("bind-ip", ip, 40, 600);
        limits.check("bind-account", Long.toString(user), 15, 600);
        Account account = findAccount("u.id = ?", user);
        if (account == null || !validPasswordInput(password) || !encoder.matches(password, account.hash())) {
            throw new BusinessException("当前密码不正确");
        }
        return account;
    }

    private Account findAccount(String condition, Object value) {
        var accounts = db.query("""
                SELECT u.id, u.password, u.phone, (u.phone IS NOT NULL AND u.phone_verified_at IS NOT NULL) AS phone_verified
                FROM t_user u
                WHERE u.deleted = 0 AND u.status = 1 AND
                """ + condition + " LIMIT 2", (rs, row) -> new Account(rs.getLong("id"), rs.getString("password"),
                rs.getString("phone"), rs.getBoolean("phone_verified")), value);
        return accounts.size() == 1 ? accounts.get(0) : null;
    }

    private void queue(Runnable task) {
        try {
            delivery.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException e) {
                    log.warn("账号验证发送任务失败，原因类型={}", e.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException e) {
            throw new BusinessException("验证服务繁忙，请稍后再试");
        }
    }

    private void validatePassword(String value) {
        RegistrationRules.password(value);
    }

    private boolean validPasswordInput(String password) {
        return password != null && password.length() <= 72 && password.indexOf(0) < 0
                && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    @PreDestroy
    void stopDelivery() {
        delivery.shutdownNow();
    }
}
