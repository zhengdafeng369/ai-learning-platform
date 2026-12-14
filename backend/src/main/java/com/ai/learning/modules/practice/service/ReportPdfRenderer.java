package com.ai.learning.modules.practice.service;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 服务端把报告 HTML 渲染为 PDF。字体优先取配置，其次探测常见中文字体，
 * 避免在生产环境出现方框字。
 */
@Component
public class ReportPdfRenderer {

    private static final String[] FONT_CANDIDATES = {
            "/Library/Fonts/Arial Unicode.ttf",
            "/System/Library/Fonts/Supplemental/Arial Unicode.ttf",
            "/usr/share/fonts/truetype/noto/NotoSansCJK-Regular.ttc",
            "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
    };

    @Value("${report.pdf.font:}")
    private String configuredFont;

    public byte[] render(String html, String baseUrl) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            builder.useFastMode();
            String font = fontPath();
            if (font != null) {
                builder.useFont(new File(font), "ReportCJK");
            }
            builder.withHtmlContent(html, baseUrl);
            builder.toStream(out);
            builder.run();
            return out.toByteArray();
        } catch (Exception error) {
            throw new IllegalStateException("生成报告 PDF 失败", error);
        }
    }

    private String fontPath() {
        if (configuredFont != null && !configuredFont.isBlank() && Files.exists(Path.of(configuredFont))) {
            return configuredFont;
        }
        for (String candidate : FONT_CANDIDATES) {
            if (Files.exists(Path.of(candidate))) return candidate;
        }
        return null;
    }
}
