package com.ai.learning.modules.practice.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.util.UploadImage;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Set;

/** 验证照片内容，并将其缩放为适合视觉模型处理的 JPEG。 */
public final class PracticePhoto {
    private PracticePhoto() {}

    public static String encode(MultipartFile file) {
        var image = UploadImage.read(file, Set.of("jpeg", "png"), 160, 1600);
        var rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        try {
            var graphics = rgb.createGraphics();
            try {
                graphics.drawImage(image, 0, 0, Color.WHITE, null);
            } finally {
                graphics.dispose();
            }
            var output = new ByteArrayOutputStream();
            if (!ImageIO.write(rgb, "jpeg", output)) throw new IOException("JPEG 编码不可用");
            return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(output.toByteArray());
        } catch (IOException e) {
            throw new BusinessException("无法准备照片，请重新上传");
        } finally {
            image.flush();
            rgb.flush();
        }
    }
}
