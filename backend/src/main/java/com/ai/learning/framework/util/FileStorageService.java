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

/**
 * 本地文件存储服务：负责上传落盘、原图读取与文件删除，所有路径都以 {@code file.upload-path} 为根。
 * <p>
 * 安全约束（改动时务必保留）：
 * <ul>
 *   <li>落盘前对子目录做 {@code normalize} 并用 {@code startsWith} 校验，防止 {@code ../} 目录穿越；</li>
 *   <li>只接受 jpg/jpeg/png/bmp/webp，后缀取自原始文件名并统一小写；</li>
 *   <li>写入先落到同目录临时文件再原子重命名，读取方不会看到半个文件；</li>
 *   <li>读取与删除同样限定在根目录内，越界、非普通文件、无法识别的类型一律按 not found 处理。</li>
 * </ul>
 * 落库保存的是服务器上的绝对路径，因此更换上传目录后需要同步处理存量记录。
 */
@Component
public class FileStorageService {
    private static final Set<String> IMAGE_EXTENSIONS = Set.of(".jpg", ".jpeg", ".png", ".bmp", ".webp");
    private static final Set<String> DOCUMENT_EXTENSIONS = Set.of(".pdf", ".docx", ".doc");

    @Value("${file.upload-path}")
    private String basePath;

    /**
     * 将 multipart 文件从临时磁盘区转移到业务目录。先写同目录临时文件，再重命名，
     * 确保读取方只看到完整文件，应用无需把整个文件读取到堆内存。
     */
    public String saveFile(MultipartFile file, String subDir) throws IOException {
        return save(file, subDir, IMAGE_EXTENSIONS, "请上传有效的 JPG、PNG、BMP 或 WEBP 图片");
    }

    /**
     * 保存教师上传的原生试卷（PDF / Word），用于学生打印原卷。
     * 与图片共用同一套落盘与目录校验逻辑，只放开后缀。
     */
    public String saveDocument(MultipartFile file, String subDir) throws IOException {
        return save(file, subDir, DOCUMENT_EXTENSIONS, "请上传 PDF 或 Word（.docx）试卷");
    }

    /** 回读学生/教师下载的原卷，PDF 内联预览，Word 作为附件下载。 */
    public ResponseEntity<Resource> document(String storedPath, String downloadName) {
        if (storedPath == null || storedPath.isBlank()) return ResponseEntity.notFound().build();
        try {
            Path root = Path.of(basePath).toRealPath();
            Path file = root.resolve(storedPath).normalize().toRealPath();
            String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
            int dot = name.lastIndexOf('.');
            if (!file.startsWith(root) || !Files.isRegularFile(file) || dot < 0) return ResponseEntity.notFound().build();
            String type = switch (name.substring(dot)) {
                case ".pdf" -> "application/pdf";
                case ".docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
                case ".doc" -> "application/msword";
                default -> null;
            };
            if (type == null) return ResponseEntity.notFound().build();
            boolean inline = ".pdf".equals(name.substring(dot));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(type))
                    .header("Content-Disposition", (inline ? "inline" : "attachment") + "; filename*=UTF-8''"
                            + java.net.URLEncoder.encode(downloadName, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20"))
                    .body(new UrlResource(file.toUri()));
        } catch (IOException | java.nio.file.InvalidPathException e) {
            return ResponseEntity.notFound().build();
        }
    }

    private String save(MultipartFile file, String subDir, Set<String> extensions, String message) throws IOException {
        String original = file.getOriginalFilename();
        String extension = original == null || original.lastIndexOf('.') < 0 ? ""
                : original.substring(original.lastIndexOf('.')).toLowerCase(Locale.ROOT);
        if (file.isEmpty() || !extensions.contains(extension)) {
            throw new com.ai.learning.framework.exception.BusinessException(message);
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

    /**
     * 按存储路径回读原图，供鉴权后的接口以流的方式返回。
     * <p>
     * 越界路径、非普通文件、非图片类型统一返回 404 而不是报错，避免暴露目录结构；
     * 响应带 {@code no-store}，防止浏览器缓存他人图片。
     *
     * @param storedPath 数据库中保存的文件路径
     * @return 图片响应；不可读时返回 404
     */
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
