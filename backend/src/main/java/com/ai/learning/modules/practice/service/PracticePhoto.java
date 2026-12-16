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

    /**
     * 把上传的照片校验、缩放并转成可直传视觉模型的 data URI。
     *
     * <p>约束：只接受 jpeg/png（按扩展名与内容校验），宽度限制 160~1600，超出范围会抛业务异常；
     * 输出统一压平到白底 RGB 的 JPEG，因此透明 PNG 的透明区会变成白色。
     * 该方法为纯内存操作，不落盘、不写库，但结果体积较大，不要对同一图片重复调用。</p>
     *
     * @param file 上传的图片文件，不能为空
     * @return 形如 {@code data:image/jpeg;base64,...} 的字符串
     * @throws BusinessException 格式不支持、尺寸不合格或 JPEG 编码失败（提示用户重新上传）
     */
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
