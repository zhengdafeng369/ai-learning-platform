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

    /**
     * 把报告 HTML 渲染成 PDF 字节流（A4，内嵌中文字体 ReportCJK）。
     *
     * <p>字体的取值顺序：配置 report.pdf.font（存在才用）→ 内置候选路径 → 都没有则不嵌字体，
     * 此时中文会变成方框，属于部署环境问题而非代码问题。方法同步执行且占用 CPU，
     * 不写临时文件，可被并发调用但大报告会显著耗时。
     *
     * @param html    完整 HTML 文档，调用方需自行转义用户文本
     * @param baseUrl 相对资源（如图片）的基准地址，可为 null
     * @return PDF 字节内容
     * @throws IllegalStateException 渲染失败（模板非法、字体损坏等）
     */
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
