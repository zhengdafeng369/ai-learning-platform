package com.ai.learning.modules.practice.controller;

import com.ai.learning.modules.practice.entity.Practice;
import com.ai.learning.modules.practice.service.PracticeAccess;
import com.ai.learning.modules.practice.service.PracticeService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;

/** 单题/图片切片读取，路径必须落在配置的切片根目录内。 */
@Component
@RequiredArgsConstructor
class PracticeCropFiles {

    private final PracticeService practiceService;
    private final PracticeAccess access;

    @Value("${practice.crop-root:${PRACTICE_CROP_ROOT:../ocr-service/outputs/crops}}")
    private String cropRoot;

    /**
     * 读取切片图片。安全约束：只允许访问 cropRoot 目录内的 .png/.jpg/.jpeg 普通文件，
     * 相对路径按「批次目录/文件名」最后两级解析，并在 toRealPath 后再次校验是否仍在根目录下，
     * 防止路径穿越；任何异常都转成 404，不向调用方暴露文件系统信息。
     *
     * <p>可读条件：当前账号可读该练习，且练习已结束（status 为 2 或 3）并有 finishTime，
     * 批改中不返回图片以保证前后端看到的是同一版切片。响应带 no-store，不做客户端缓存。</p>
     *
     * @param figureIndex 为 null 取题目主切片，非 null 取第 figureIndex 张配图
     * @return 200 + 图片流，或 404（无权、未结束、路径非法、文件不存在）
     */
    ResponseEntity<Resource> crop(Long practiceId, Long questionId, Integer figureIndex) {
        Practice practice = practiceService.getById(practiceId);
        if (!access.canRead(access.current(), practice)
                || practice.getFinishTime() == null || (!Byte.valueOf((byte) 2).equals(practice.getStatus()) && !Byte.valueOf((byte) 3).equals(practice.getStatus()))) {
            return ResponseEntity.notFound().build();
        }

        String cropPath = figureIndex == null ? practiceService.getQuestionCropPath(practiceId, questionId)
                : practiceService.getQuestionFigurePath(practiceId, questionId, figureIndex);
        if (cropPath == null || cropPath.isBlank()) {
            return ResponseEntity.notFound().build();
        }

        try {
            Path configuredRoot = Path.of(cropRoot).toAbsolutePath().normalize();
            Path root = configuredRoot.toRealPath();
            Path stored = Path.of(cropPath).normalize();
            // OCR 的相对路径以批次目录和图片文件名结尾，Java 与 Python 的工作目录不同。
            if (!stored.isAbsolute() && stored.getNameCount() < 2) {
                return ResponseEntity.notFound().build();
            }
            Path prefix = stored.getParent() == null ? null : stored.getParent().getParent();
            if (!stored.isAbsolute() && prefix != null && !root.endsWith(prefix) && !configuredRoot.endsWith(prefix)) {
                return ResponseEntity.notFound().build();
            }
            Path image = (stored.isAbsolute() ? stored :
                    root.resolve(stored.subpath(stored.getNameCount() - 2, stored.getNameCount()))).toRealPath();
            if (!image.startsWith(root) || !Files.isRegularFile(image)) {
                return ResponseEntity.notFound().build();
            }
            String name = image.getFileName().toString().toLowerCase(Locale.ROOT);
            MediaType type;
            if (name.endsWith(".png")) {
                type = MediaType.IMAGE_PNG;
            } else if (name.endsWith(".jpg") || name.endsWith(".jpeg")) {
                type = MediaType.IMAGE_JPEG;
            } else {
                return ResponseEntity.notFound().build();
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(type)
                    .body(new UrlResource(image.toUri()));
        } catch (IOException | InvalidPathException e) {
            return ResponseEntity.notFound().build();
        }
    }
}
