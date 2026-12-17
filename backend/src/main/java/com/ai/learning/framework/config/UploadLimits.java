package com.ai.learning.framework.config;

import com.ai.learning.framework.util.UploadImage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;

/**
 * 图片上传上限配置：把 {@code upload.max-image-mb} 注入 {@link UploadImage} 的静态校验。
 * <p>
 * 默认 5 MB，环境变量沿用 ocr-service 同名的 {@code UPLOAD_MAX_FILE_SIZE_MB}，两端改同一个值即可对齐。
 * 该值还受 multipart 单文件上限（{@code UPLOAD_MAX_FILE_SIZE}，默认 20MB）约束：超过时图片会先被容器拒绝，
 * 所以启动时对超限配置给出告警，非法值（≤0）直接启动失败，避免所有图片都被拒。
 */
@Slf4j
@Component
public class UploadLimits {
    @Value("${upload.max-image-mb:5}")
    private int maxImageMb;

    @PostConstruct
    void apply() {
        if (maxImageMb <= 0) {
            throw new IllegalStateException("upload.max-image-mb 必须大于 0");
        }
        if (maxImageMb > 20) {
            log.warn("图片上限 {} MB 超过 multipart 单文件上限 20 MB，超出部分会先被容器拒绝", maxImageMb);
        }
        UploadImage.configureLimit(maxImageMb * 1024L * 1024L);
        log.info("图片上传上限设置为 {} MB", maxImageMb);
    }
}
