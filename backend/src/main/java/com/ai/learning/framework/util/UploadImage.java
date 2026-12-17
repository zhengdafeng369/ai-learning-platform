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
    /** 单张图片默认上限 5 MB，启动时由 upload.max-image-mb（UPLOAD_MAX_FILE_SIZE_MB）覆盖。 */
    private static final long DEFAULT_MAX_IMAGE_BYTES = 5L * 1024 * 1024;
    private static volatile long maxImageBytes = DEFAULT_MAX_IMAGE_BYTES;

    private UploadImage() {}

    /** 由 UploadLimits 在启动时调用，注入配置的单张图片上限（字节）。 */
    public static void configureLimit(long bytes) {
        if (bytes > 0) maxImageBytes = bytes;
    }

    /**
     * 校验并解码上传图片。
     * <p>
     * 校验顺序：非空 → 单张上限（默认 5MB，可配）→ 后缀白名单（jpg 归一为 jpeg）→ 用 ImageIO 探测真实格式并要求与后缀一致
     * → 短边与总像素上限（3200 万）→ 按 sampleSide 采样解码。采样解码是为了不把整张大图读进堆内存，
     * 因此返回的图像尺寸会小于原图，只适合做识别或缩略，不要用于需要原分辨率的输出。
     * 任何格式异常统一抛 {@code BusinessException}，给出可直接展示给用户的提示。
     *
     * @param file        上传文件
     * @param formats     允许的真实格式集合（小写，如 jpeg/png）
     * @param minimumSide 短边最小像素
     * @param sampleSide  采样后目标边长
     * @return 解码后的图像
     */
    public static BufferedImage read(MultipartFile file, Set<String> formats, int minimumSide, int sampleSide) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("图片不能为空");
        }
        if (file.getSize() > maxImageBytes) {
            throw new BusinessException("单张图片最多 " + maxImageBytes / (1024 * 1024) + " MB，请压缩后重新上传");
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

    /**
     * 校验试卷/答题卡照片：只接受 jpeg/png/bmp，短边至少 160 像素，按 950 边长采样。
     * <p>
     * 只做校验，不返回图像；解码结果立即 flush 释放本地图片资源。
     *
     * @param file 上传文件
     */
    public static void validatePaper(MultipartFile file) {
        read(file, Set.of("jpeg", "png", "bmp"), 160, 950).flush();
    }
}
