package com.ai.learning.framework.util;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Component
public class FileStorageService {
    private static final Set<String> IMAGE_EXTENSIONS = Set.of(".jpg", ".jpeg", ".png", ".bmp", ".webp");

    @Value("${file.upload-path}")
    private String basePath;

    /**
     * 将 multipart 文件从临时磁盘区转移到业务目录。先写同目录临时文件，再重命名，
     * 确保读取方只看到完整文件，应用无需把整个文件读取到堆内存。
     */
    public String saveFile(MultipartFile file, String subDir) throws IOException {
        String original = file.getOriginalFilename();
        String extension = original == null || original.lastIndexOf('.') < 0 ? ""
                : original.substring(original.lastIndexOf('.')).toLowerCase(Locale.ROOT);
        if (file.isEmpty() || !IMAGE_EXTENSIONS.contains(extension)) {
            throw new com.ai.learning.framework.exception.BusinessException("请上传有效的 JPG、PNG、BMP 或 WEBP 图片");
        }

        Path root = Files.createDirectories(Path.of(basePath).toAbsolutePath().normalize()).toRealPath();
        Path dir = root.resolve(subDir).normalize();
        if (!dir.startsWith(root)) throw new IOException("上传目录无效");
        dir = Files.createDirectories(dir).toRealPath();
        if (!dir.startsWith(root)) throw new IOException("上传目录超出存储范围");

        String filename = UUID.randomUUID() + extension;
        Path target = dir.resolve(filename);
        Path staging = Files.createTempFile(dir, ".upload-", ".part");
        try {
            file.transferTo(staging.toFile());
            try {
                Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(staging, target);
            }
            return target.toString();
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    public ResponseEntity<Resource> originalImage(String storedPath) {
        if (storedPath == null || storedPath.isBlank()) return ResponseEntity.notFound().build();
        try {
            Path root = Path.of(basePath).toRealPath();
            Path image = root.resolve(storedPath).normalize().toRealPath();
            String name = image.getFileName().toString().toLowerCase(Locale.ROOT);
            int dot = name.lastIndexOf('.');
            if (!image.startsWith(root) || !Files.isRegularFile(image) || dot < 0) {
                return ResponseEntity.notFound().build();
            }
            String type = switch (name.substring(dot)) {
                case ".png" -> "image/png";
                case ".jpg", ".jpeg" -> "image/jpeg";
                case ".bmp" -> "image/bmp";
                case ".webp" -> "image/webp";
                default -> null;
            };
            if (type == null) return ResponseEntity.notFound().build();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(type))
                    .body(new UrlResource(image.toUri()));
        } catch (IOException | java.nio.file.InvalidPathException e) {
            return ResponseEntity.notFound().build();
        }
    }

    /** 兼容数据库中已有的绝对路径，仅删除存储根目录内的文件。 */
    public void deleteStoredFile(String storedPath) throws IOException {
        if (storedPath == null || storedPath.isBlank()) return;
        Path root = Path.of(basePath).toRealPath();
        Path path = root.resolve(storedPath).normalize();
        try {
            Path parent = path.getParent();
            if (parent == null || !parent.toRealPath().startsWith(root)) return;
            Path real = path.toRealPath();
            if (real.startsWith(root) && Files.isRegularFile(real)) Files.deleteIfExists(path);
        } catch (java.nio.file.NoSuchFileException ignored) {
            // Cleanup is idempotent if the file has already been removed.
        }
    }
}
