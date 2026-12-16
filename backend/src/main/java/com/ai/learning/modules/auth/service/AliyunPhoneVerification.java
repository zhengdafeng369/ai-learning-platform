package com.ai.learning.modules.auth.service;

import com.ai.learning.framework.exception.BusinessException;
import com.aliyun.dypnsapi20170525.Client;
import com.aliyun.dypnsapi20170525.models.CheckSmsVerifyCodeRequest;
import com.aliyun.dypnsapi20170525.models.SendSmsVerifyCodeRequest;
import com.aliyun.teaopenapi.models.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import lombok.extern.slf4j.Slf4j;

/**
 * 阿里云号码认证（dypnsapi）短信验证码通道的封装：下发验证码、核验验证码。
 *
 * <p>验证码本身由阿里云生成并保存，本地只保存 nonce（outId）用于把「发出去的码」和「待核验的码」关联起来，
 * 因此服务端不接触明文验证码。AK/签名/模板均来自配置项，任一缺失时 {@link #requireConfigured}
 * 会抛出业务异常，由调用方决定降级或提示。网络异常统一转成业务提示，不向外暴露 SDK 细节。
 */
@Slf4j
@Component
public class AliyunPhoneVerification {
    @Value("${ALIYUN_SMS_ACCESS_KEY_ID:}") private String accessKey;
    @Value("${ALIYUN_SMS_ACCESS_KEY_SECRET:}") private String secret;
    @Value("${ALIYUN_SMS_SIGN_NAME:}") private String sign;
    @Value("${ALIYUN_SMS_TEMPLATE_CODE:}") private String template;
    @Value("${ALIYUN_SMS_SCHEME_NAME:}") private String scheme;

    /**
     * 校验短信通道必要配置是否齐全（AK、签名、模板），缺失即视为不可用。
     *
     * @throws BusinessException 短信验证暂不可用
     */
    public void requireConfigured() {
        if (accessKey.isBlank() || secret.isBlank() || sign.isBlank() || template.isBlank())
            throw new BusinessException("短信验证暂不可用");
    }

    private Client client() throws Exception {
        return new Client(new Config().setAccessKeyId(accessKey).setAccessKeySecret(secret)
                .setEndpoint("dypnsapi.aliyuncs.com").setConnectTimeout(3000).setReadTimeout(5000));
    }

    /**
     * 下发 6 位数字验证码，有效期 5 分钟、同号码重发间隔 60 秒；nonce 作为 outId 透传给阿里云，
     * 核验时需要用同一个 nonce 才能对上。
     *
     * @throws BusinessException 配置缺失或下发失败（含通道限流）
     */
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

    /**
     * 核验验证码是否正确。
     *
     * @return true 仅当阿里云返回 PASS；调用异常或返回非 OK 一律 false（由上层按验证码错误处理）
     */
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
