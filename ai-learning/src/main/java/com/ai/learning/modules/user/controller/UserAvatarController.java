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

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/user/profile/avatar")
public class UserAvatarController {
    private static final String DEFAULT_AVATAR = loadDefaultAvatar();

    private final BillingService account;
    private final JdbcTemplate db;

    @GetMapping
    public ResponseEntity<Result<String>> read() {
        byte[] png = db.query("SELECT avatar_png FROM t_user_avatar WHERE user_id=?",
                row -> row.next() ? row.getBytes(1) : null, account.currentUser());
        String avatar = png == null ? DEFAULT_AVATAR : dataUrl(png);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(avatar));
    }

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
