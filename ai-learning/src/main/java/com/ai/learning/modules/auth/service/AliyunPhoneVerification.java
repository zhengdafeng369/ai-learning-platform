package com.ai.learning.modules.auth.service;

import com.ai.learning.framework.exception.BusinessException;
import com.aliyun.dypnsapi20170525.Client;
import com.aliyun.dypnsapi20170525.models.CheckSmsVerifyCodeRequest;
import com.aliyun.dypnsapi20170525.models.SendSmsVerifyCodeRequest;
import com.aliyun.teaopenapi.models.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
public class AliyunPhoneVerification {
    @Value("${ALIYUN_SMS_ACCESS_KEY_ID:}") private String accessKey;
    @Value("${ALIYUN_SMS_ACCESS_KEY_SECRET:}") private String secret;
    @Value("${ALIYUN_SMS_SIGN_NAME:}") private String sign;
    @Value("${ALIYUN_SMS_TEMPLATE_CODE:}") private String template;
    @Value("${ALIYUN_SMS_SCHEME_NAME:}") private String scheme;

    public void requireConfigured() {
        if (accessKey.isBlank() || secret.isBlank() || sign.isBlank() || template.isBlank())
            throw new BusinessException("短信验证暂不可用");
    }

    private Client client() throws Exception {
        return new Client(new Config().setAccessKeyId(accessKey).setAccessKeySecret(secret)
                .setEndpoint("dypnsapi.aliyuncs.com").setConnectTimeout(3000).setReadTimeout(5000));
    }

    public void send(String phone, String nonce) {
        requireConfigured();
        try {
            var response = client().sendSmsVerifyCode(new SendSmsVerifyCodeRequest()
                    .setPhoneNumber(phone).setCountryCode("86").setOutId(nonce)
                    .setSchemeName(scheme.isBlank() ? null : scheme).setSignName(sign).setTemplateCode(template)
                    .setTemplateParam("{\"code\":\"##code##\",\"min\":\"5\"}")
                    .setCodeLength(6L).setCodeType(1L).setValidTime(300L).setInterval(60L).setReturnVerifyCode(false));
            if (response.body != null && "OK".equals(response.body.code)) return;
        } catch (Exception error) {
            log.warn("短信发送调用失败，异常类型={}", error.getClass().getSimpleName());
        }
        throw new BusinessException("短信发送失败，请稍后重试");
    }

    public boolean check(String phone, String nonce, String code) {
        requireConfigured();
        try {
            var response = client().checkSmsVerifyCode(new CheckSmsVerifyCodeRequest().setPhoneNumber(phone)
                    .setCountryCode("86").setOutId(nonce).setSchemeName(scheme.isBlank() ? null : scheme).setVerifyCode(code));
            return response.body != null && "OK".equals(response.body.code) && response.body.model != null
                    && "PASS".equals(response.body.model.verifyResult);
        } catch (Exception error) {
            log.warn("短信核验调用失败，异常类型={}", error.getClass().getSimpleName());
            return false;
        }
    }
}
