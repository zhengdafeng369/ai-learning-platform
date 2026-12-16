package com.ai.learning.framework.util;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.Base64;

/**
 * 图片处理工具：等比例缩小到指定最大宽度、按质量压缩、转 data URI Base64。
 * <p>
 * 只用 JDK 自带的 AWT/ImageIO，不引入第三方图形库。两点副作用需注意：
 * 缩放后的输出固定为 {@code TYPE_INT_RGB} 并以 jpg 序列化，透明通道会丢失（PNG 透明底会变黑）；
 * quality 仅对 JPEG 生效，其它格式走 ImageIO 默认编码。
 * Base64 结果会膨胀约 4/3，仅用于把图片塞进 JSON 的小图场景，大图请走文件接口。
 */
public class ImageUtils {

    /**
     * 等比例压缩图片至指定最大宽度
     * @param file      源文件
     * @param maxWidth  最大宽度（像素）
     * @param quality   压缩质量（0~1），仅对 JPEG 有效
     * @return 压缩后的图片字节数组
     */
    public static byte[] compressImage(File file, int maxWidth, float quality) throws IOException {
        BufferedImage original = ImageIO.read(file);
        if (original == null) {
            throw new IOException("无法读取图片：" + file.getAbsolutePath());
        }
        int width = original.getWidth();
        int height = original.getHeight();

        if (width <= maxWidth) {
            // 无需缩放，直接转为字节
            return toByteArray(original, getFormatName(file), quality);
        }

        int newHeight = (int) ((double) maxWidth / width * height);
        Image scaled = original.getScaledInstance(maxWidth, newHeight, Image.SCALE_SMOOTH);
        BufferedImage output = new BufferedImage(maxWidth, newHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = output.createGraphics();
        g2d.drawImage(scaled, 0, 0, null);
        g2d.dispose();

        return toByteArray(output, "jpg", quality);
    }

    /**
     * 将图片字节数组转为带 data URI 前缀的 Base64 字符串
     * @param imageBytes      图片字节
     * @param originalFileName 原始文件名（用于判断 MIME 类型）
     * @return data:image/xxx;base64,.....
     */
    public static String toBase64(byte[] imageBytes, String originalFileName) {
        String mime = "image/jpeg";
        if (originalFileName != null) {
            String lower = originalFileName.toLowerCase();
            if (lower.endsWith(".png")) mime = "image/png";
            else if (lower.endsWith(".gif")) mime = "image/gif";
            else if (lower.endsWith(".webp")) mime = "image/webp";
        }
        return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(imageBytes);
    }

    // --- 私有方法 ---

    private static byte[] toByteArray(BufferedImage image, String format, float quality) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        if ("jpg".equalsIgnoreCase(format) || "jpeg".equalsIgnoreCase(format)) {
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
            ImageOutputStream ios = ImageIO.createImageOutputStream(baos);
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.write(null, new IIOImage(image, null, null), param);
            ios.close();
            writer.dispose();
        } else {
            ImageIO.write(image, format, baos);
        }
        return baos.toByteArray();
    }

    private static String getFormatName(File file) {
        String name = file.getName().toLowerCase();
        if (name.endsWith(".png")) return "png";
        if (name.endsWith(".gif")) return "gif";
        if (name.endsWith(".webp")) return "webp";
        return "jpg";
    }
}