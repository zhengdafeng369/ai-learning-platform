package com.ai.learning.framework.util;

import com.ai.learning.framework.exception.BusinessException;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;

/** 校验实际图片格式，并在解码前限制像素数。按用途采样，避免将完整大图解码到堆内存。 */
public final class UploadImage {
    private UploadImage() {}

    public static BufferedImage read(MultipartFile file, Set<String> formats, int minimumSide, int sampleSide) {
        if (file == null || file.isEmpty() || file.getSize() > 5L * 1024 * 1024) {
            throw new BusinessException("图片不能为空，单张最多 5 MB");
        }
        String name = file.getOriginalFilename();
        int dot = name == null ? -1 : name.lastIndexOf('.');
        String suffix = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (suffix.equals("jpg")) suffix = "jpeg";
        if (!formats.contains(suffix)) throw new BusinessException("图片文件名后缀不受支持");

        try (var raw = file.getInputStream(); var stream = new MemoryCacheImageInputStream(raw)) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IOException("未知图片格式");
            var reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                if (!reader.getFormatName().equalsIgnoreCase(suffix)) {
                    throw new IOException("图片格式与文件名不符");
                }
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (Math.min(width, height) < minimumSide || (long) width * height > 32_000_000) {
                    throw new BusinessException("图片短边至少 " + minimumSide + " 像素，总像素不得超过 3200 万");
                }
                int sampling = Math.max(1, (Math.max(width, height) + sampleSide - 1) / sampleSide);
                var parameters = reader.getDefaultReadParam();
                parameters.setSourceSubsampling(sampling, sampling, 0, 0);
                var image = reader.read(0, parameters);
                if (image == null) throw new IOException("无法解码图片");
                return image;
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException | IndexOutOfBoundsException e) {
            throw new BusinessException("图片已损坏或实际格式与文件名不符，请重新选择");
        }
    }

    public static void validatePaper(MultipartFile file) {
        read(file, Set.of("jpeg", "png", "bmp"), 160, 950).flush();
    }
}
