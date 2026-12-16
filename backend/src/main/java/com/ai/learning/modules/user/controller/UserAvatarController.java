package com.ai.learning.modules.user.controller;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.Result;
import com.ai.learning.framework.util.UploadImage;
import com.ai.learning.modules.billing.BillingService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Base64;
import java.util.Set;

/**
 * 当前登录用户的头像读写，头像以 PNG 二进制存放在 t_user_avatar（一人一行），以 data URL 返回给前端。
 *
 * <p>只操作「自己」的头像，用户 ID 取自登录态；未上传过时返回内置默认头像。
 * 上传会强制转成 PNG 并限制为 32~256 像素的图片，非 JPEG/PNG 或超限会被拒绝。
 * 响应统一 no-store，避免换头像后前端拿到缓存。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/user/profile/avatar")
public class UserAvatarController {
    private static final String DEFAULT_AVATAR = loadDefaultAvatar();

    private final BillingService account;
    private final JdbcTemplate db;

    /**
     * 读取当前用户的头像，返回 data:image/png;base64 字符串；没有则返回默认头像。
     */
    @GetMapping
    public ResponseEntity<Result<String>> read() {
        byte[] png = db.query("SELECT avatar_png FROM t_user_avatar WHERE user_id=?",
                row -> row.next() ? row.getBytes(1) : null, account.currentUser());
        String avatar = png == null ? DEFAULT_AVATAR : dataUrl(png);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(avatar));
    }

    /**
     * 上传并保存头像（覆盖旧图，一人一行 upsert），返回新的 data URL。
     *
     * @throws BusinessException 图片格式/尺寸不合规或 PNG 编码失败
     */
    @PutMapping(consumes = "multipart/form-data")
    public Result<String> save(@RequestParam MultipartFile file) {
        long user = account.currentUser();
        var image = UploadImage.read(file, Set.of("jpeg", "png"), 32, 256);
        byte[] png;
        try (var output = new ByteArrayOutputStream()) {
            if (!ImageIO.write(image, "png", output)) throw new IOException("PNG encoder unavailable");
            png = output.toByteArray();
        } catch (IOException error) {
            throw new BusinessException("头像无法保存，请重新选择图片");
        } finally {
            image.flush();
        }
        db.update("""
                INSERT INTO t_user_avatar (user_id, avatar_png) VALUES (?,?)
                ON DUPLICATE KEY UPDATE avatar_png=VALUES(avatar_png)
                """, user, png);
        return Result.success(dataUrl(png));
    }

    private static String loadDefaultAvatar() {
        try (var resource = new ClassPathResource("default-avatar.png").getInputStream()) {
            return dataUrl(resource.readAllBytes());
        } catch (IOException error) {
            throw new UncheckedIOException("无法读取默认头像", error);
        }
    }

    private static String dataUrl(byte[] png) {
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(png);
    }
}
