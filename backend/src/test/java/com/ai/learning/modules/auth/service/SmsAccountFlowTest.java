package com.ai.learning.modules.auth.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.user.entity.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.ResultSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SmsAccountFlowTest {
    private static final String PHONE = "19900000001";
    private static final String SMS_CODE = "341825";
    private static final String PASSWORD = "test-password-001";

    private final AuthService auth = mock(AuthService.class);
    private final AuthLimits limits = mock(AuthLimits.class);
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final AliyunPhoneVerification aliyun = mock(AliyunPhoneVerification.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final PhoneChallenges phones = new PhoneChallenges(aliyun, limits, redis, db) {
        @Override
        boolean localSwitchFilePresent() {
            return false;
        }
    };
    @SuppressWarnings("unchecked")
    private final com.ai.learning.modules.billing.CooperationService cooperation = mock(com.ai.learning.modules.billing.CooperationService.class);
    private final AccountRecovery accounts = new AccountRecovery(auth, phones, cooperation, limits, db, encoder,
            mock(com.ai.learning.modules.permissions.StudentAccess.class));

    @AfterEach
    void stopWorker() {
        accounts.stopDelivery();
    }

    @Test
    void disabledSmsAcceptsSixDigitsWithoutSendingOrCreatingAChallenge() {
        ReflectionTestUtils.setField(phones, "smsEnabled", false);
        ReflectionTestUtils.setField(phones, "localSwitch", true);

        phones.send(PHONE, "register", "127.0.0.1");
        assertNull(phones.verify(PHONE, "register", "012345"));
        assertThrows(BusinessException.class, () -> phones.verify(PHONE, "register", "12345"));
        assertThrows(BusinessException.class, () -> phones.verify(PHONE, "register", "12345A"));
        verifyNoInteractions(aliyun, redis);
    }

    @Test
    void simulatedRegistrationDoesNotMarkPhoneVerified() {
        ReflectionTestUtils.setField(phones, "smsEnabled", false);
        ReflectionTestUtils.setField(phones, "localSwitch", true);

        accounts.register(new AccountRecovery.Registration("测试学生", PHONE, PASSWORD,
                "INDEPENDENT_STUDENT", "012345", null, null, null, null, null, null, "初中一年级", null), "127.0.0.1");

        verify(auth).register(any(User.class));
        verify(db, never()).update(contains("phone_verified_at"), any(), any());
    }

    @Test
    void studentRegistrationRequiresGrade() {
        var form = new AccountRecovery.Registration("测试学生", PHONE, PASSWORD,
                "INDEPENDENT_STUDENT", SMS_CODE, null);
        var error = assertThrows(BusinessException.class, () -> accounts.register(form, "127.0.0.1"));
        assertEquals("请选择年级", error.getMessage());
    }

    @Test
    void studentRegistrationRejectsUnknownGrade() {
        var form = new AccountRecovery.Registration("测试学生", PHONE, PASSWORD,
                "INDEPENDENT_STUDENT", SMS_CODE, null, null, null, null, null, null, "九年级", null);
        var error = assertThrows(BusinessException.class, () -> accounts.register(form, "127.0.0.1"));
        assertEquals("请选择有效的年级", error.getMessage());
    }

    @Test
    void registrationRequiresSmsAndPersistsVerifiedPhone() {
        var request = new AccountRecovery.Registration("测试学生", PHONE, PASSWORD,
                "INDEPENDENT_STUDENT", SMS_CODE, "A1B2C3D4E5F6", null, null, null, null, null, "初中一年级", null);
        mockSms("register");
        when(cooperation.studentInvite(eq("A1B2C3D4E5F6"), anyBoolean()))
                .thenReturn(new com.ai.learning.modules.billing.CooperationService.StudentInvite(7L, "测试机构", "GENERAL"));
        doAnswer(call -> {
            User user = call.getArgument(0);
            assertEquals(PHONE, user.getPhone());
            user.setId(42L);
            return null;
        }).when(auth).register(any(User.class));

        accounts.register(request, "127.0.0.1");

        verify(auth).register(any(User.class));
        verify(cooperation).registerStudentReferral(42L, 7L);
        verify(db).update(eq("UPDATE t_user SET phone_verified_at = ? WHERE id = ?"), any(java.sql.Timestamp.class), eq(42L));
    }

    @Test
    void deepInviteRegistersStudentInInstitution() {
        String invite = "A1B2C3D4E5F6";
        mockSms("register");
        when(cooperation.studentInvite(eq(invite), anyBoolean()))
                .thenReturn(new com.ai.learning.modules.billing.CooperationService.StudentInvite(7L, "测试机构", "DEEP"));
        doAnswer(call -> {
            User user = call.getArgument(0);
            assertEquals("STUDENT", user.getRole());
            assertEquals(7L, user.getTenantId());
            assertEquals((byte) 2, user.getGender());
            assertEquals(java.time.LocalDate.of(2012, 9, 1), user.getBirthday());
            user.setId(42L);
            return null;
        }).when(auth).register(any(User.class));

        accounts.register(new AccountRecovery.Registration("测试学生", PHONE, PASSWORD,
                "INDEPENDENT_STUDENT", SMS_CODE, invite, null, null, null, (byte) 2,
                java.time.LocalDate.of(2012, 9, 1), "初一", "示例地址"), "127.0.0.1");

        verify(db).update(contains("INSERT INTO t_student_info"), eq(42L), eq(7L), eq("初中一年级"), eq("示例地址"));
        verify(cooperation, never()).registerStudentReferral(anyLong(), anyLong());
    }

    @Test
    void resetsVerifiedAccountViaSms() throws Exception {
        String hash = encoder.encode("old-test-password");
        mockAccount(hash, true);
        mockSms("reset-sms:42:" + hash);
        when(db.update(contains("phone_verified_at IS NOT NULL"), anyString(), eq(42L), eq(PHONE), eq(true), eq(hash))).thenReturn(1);

        accounts.resetSms(PHONE, SMS_CODE, PASSWORD, "127.0.0.1");

        var newHash = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(db).update(contains("phone_verified_at IS NOT NULL"), newHash.capture(), eq(42L), eq(PHONE), eq(true), eq(hash));
        assertTrue(encoder.matches(PASSWORD, newHash.getValue()));
    }

    @Test
    void unverifiedAccountCannotResetUsingSms() throws Exception {
        mockAccount("not-used", false);
        assertThrows(BusinessException.class, () -> accounts.resetSms(PHONE, SMS_CODE, PASSWORD, "127.0.0.1"));
        verifyNoInteractions(aliyun);
    }

    @Test
    void rejectsWrongExpiredAndConsumedResetChallenges() {
        String scope = "reset-sms:42:old-password-hash";
        mockSms(scope);
        String key = "auth:sms:" + AuthSessions.fingerprint(scope + ":" + PHONE);
        when(redis.opsForValue().get(key)).thenReturn(null, "test-out-id", "test-out-id", null);

        assertThrows(BusinessException.class, () -> phones.verify(PHONE, scope, SMS_CODE));
        assertThrows(BusinessException.class, () -> phones.verify(PHONE, scope, "000000"));
        assertNotNull(phones.verify(PHONE, scope, SMS_CODE));
        assertThrows(BusinessException.class, () -> phones.verify(PHONE, scope, SMS_CODE));

        verify(aliyun).check(PHONE, "test-out-id", SMS_CODE);
        verify(redis).execute(any(RedisScript.class), eq(List.of(key)), eq("test-out-id"));
    }

    @SuppressWarnings("unchecked")
    private void mockSms(String scope) {
        String key = "auth:sms:" + AuthSessions.fingerprint(scope + ":" + PHONE);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(key)).thenReturn("test-out-id");
        when(aliyun.check(PHONE, "test-out-id", SMS_CODE)).thenReturn(true);
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenReturn(1L);
    }

    @SuppressWarnings("unchecked")
    private void mockAccount(String hash, boolean verified) throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getLong("id")).thenReturn(42L);
        when(row.getString("password")).thenReturn(hash);
        when(row.getString("phone")).thenReturn(PHONE);
        when(row.getBoolean("phone_verified")).thenReturn(verified);
        when(db.query(contains("u.phone = ?"), any(RowMapper.class), eq(PHONE)))
                .thenAnswer(call -> List.of(((RowMapper<?>) call.getArgument(1)).mapRow(row, 0)));
    }
}
