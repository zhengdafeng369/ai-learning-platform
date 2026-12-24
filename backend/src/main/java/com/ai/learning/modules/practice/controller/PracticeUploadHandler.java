package com.ai.learning.modules.practice.controller;

import com.ai.learning.framework.util.FileStorageService;
import com.ai.learning.framework.util.UploadImage;
import com.ai.learning.modules.billing.PackageUsage;
import com.ai.learning.modules.permissions.FeaturePermissions;
import com.ai.learning.modules.practice.SubjectAvailability;
import com.ai.learning.modules.practice.SubjectRules;
import com.ai.learning.modules.practice.assignment.ClassPaperAssignments;
import com.ai.learning.modules.practice.dto.PracticeUploadDTO;
import com.ai.learning.modules.practice.entity.PracticeImage;
import com.ai.learning.modules.practice.service.PracticeOperations;
import com.ai.learning.modules.practice.service.PracticeService;
import com.ai.learning.modules.tenant.service.InstitutionCapacity;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 练习上传落库与文件清理，事务由调用方 Controller 开启。 */
@Slf4j
@Component
@RequiredArgsConstructor
class PracticeUploadHandler {

    private final PracticeService practiceService;
    private final ClassPaperAssignments classPapers;
    private final FeaturePermissions featurePermissions;
    private final PracticeOperations operations;
    private final FileStorageService fileStorageService;
    private final InstitutionCapacity capacity;
    private final UserService userService;
    private final PackageUsage packageUsage;
    private final SubjectAvailability subjects;

    /**
     * 校验、落盘并登记一次练习上传，返回练习 ID。
     *
     * <p>顺序有业务含义，改动前请确认：① 整批文件先做格式/尺寸/解码校验（避免只存了半批）；
     * ② 预占机构存储容量与 AI 请求额度、套餐批改额度，再锁机构与作业行（与重跑保持同一加锁顺序，防死锁）；
     * ③ 作业交卷场景用作业的标题与学科覆盖请求值，防止学生篡改；④ 落盘后再写库，并注册事务回滚钩子清理文件。
     * 文件系统不在事务内，任何异常都会在 catch 中回收已写入的页。</p>
     *
     * <p>其他约束：考试时间不能晚于当前时间（Asia/Shanghai）；独立账号（INDEPENDENT 前缀）不归属机构容量；
     * 学科需在开放列表内（SubjectAvailability）。本方法依赖调用方已开启事务，单独调用不会回滚。</p>
     *
     * @return 新练习 ID 的字符串形式
     * @throws IOException 文件写入失败（此时已落盘文件会被清理）
     * @throws com.ai.learning.framework.exception.BusinessException 校验不通过、无交卷权限、学科未开放或容量不足
     */
    String upload(PracticeUploadDTO dto, HttpServletRequest request) throws IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Long userId = (Long) authentication.getPrincipal();
        User user = userService.getById(userId);
        if (user == null) {
            log.error("[练习上传] 用户不存在，用户ID: {}", userId);
            throw new RuntimeException("用户不存在");
        }
        var examTime = dto.getExamTime();
        if (examTime != null && examTime.isAfter(LocalDateTime.now(ZoneId.of("Asia/Shanghai")))) {
            throw new com.ai.learning.framework.exception.BusinessException("考试时间不能晚于当前时间");
        }
        Long assignmentId = dto.getAssignmentId();
        if ("STUDENT".equals(user.getRole())) {
            if (assignmentId == null) {
                if (!classPapers.hasPendingAssignmentForUpload()) {
                    throw new com.ai.learning.framework.exception.BusinessException("当前没有待完成的作业，无法上传");
                }
                throw new com.ai.learning.framework.exception.BusinessException("请从待完成作业进入上传");
            }
            classPapers.requirePendingAssignmentForUpload(assignmentId);
        }
        if (assignmentId != null && !featurePermissions.allows(
                "STUDENT", "/api/practice/assignments/" + assignmentId + "/submit", "POST")) {
            throw new com.ai.learning.framework.exception.BusinessException("当前账号没有交卷权限");
        }
        // 批次全部通过格式、尺寸与解码校验，再保存任何一页或预占额度。
        dto.getPaperFiles().forEach(UploadImage::validatePaper);
        if (dto.getAnswerFiles() != null) dto.getAnswerFiles().forEach(UploadImage::validatePaper);
        Long institution = user.getUserType() != null && user.getUserType().startsWith("INDEPENDENT")
                ? null : user.getTenantId();
        long bytes = dto.getPaperFiles().stream().mapToLong(MultipartFile::getSize).sum();
        if (dto.getAnswerFiles() != null) bytes += dto.getAnswerFiles().stream().mapToLong(MultipartFile::getSize).sum();
        // 与重跑保持一致，先锁机构容量，再锁已有练习和交卷记录。
        capacity.requireUploadStorage(institution, bytes);
        Long previousAssignmentPracticeId = null;
        if (assignmentId != null) {
            var heading = classPapers.lockForUpload(assignmentId);
            previousAssignmentPracticeId = heading.previousPracticeId();
            dto.setTitle(heading.title());
            dto.setSubject(heading.subject());
        }
        dto.setSubject(SubjectRules.schoolSubject(dto.getSubject()));
        subjects.requireOpen(dto.getSubject());
        String date = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString().replace('-', '/');
        String batchDir = "practice/tenant-" + Objects.toString(user.getTenantId(), "independent")
                + "/" + date + "/user-" + userId + "/" + UUID.randomUUID();
        List<String> saved = new ArrayList<>();

        log.info("练习上传开始，actorId={}", userId);

        try {
            capacity.reserveAiRequest(institution);
            String quota = packageUsage.reserveGrading(userId, user.getRole());
            List<PracticeImage> paperImages = buildImageList(dto.getPaperFiles(), batchDir + "/paper", 1, saved);
            List<PracticeImage> answerImages = buildImageList(dto.getAnswerFiles(), batchDir + "/answer", 2, saved);

            Long practiceId = practiceService.createPracticeWithImages(
                    userId,
                    dto.getTitle(),
                    dto.getSubject(),
                    userId.toString(),
                    paperImages,
                    answerImages
            );
            operations.recordExamTime(practiceId, examTime);
            operations.recordUploadOrigin(practiceId, request);
            packageUsage.attachGrading(quota, practiceId);
            if (assignmentId != null) classPapers.markSubmitted(assignmentId, practiceId, previousAssignmentPracticeId);
            // 数据库提交失败时，移除已写入文件系统的上传件。
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) {
                        for (String path : saved) {
                            try {
                                fileStorageService.deleteStoredFile(path);
                            } catch (IOException error) {
                                log.warn("回滚练习上传文件失败，practiceId={}", practiceId, error);
                            }
                        }
                    }
                }
            });
            log.info("练习已登记，practiceId={}, actorId={}, paperPages={}, answerPages={}",
                    practiceId, userId, paperImages.size(), answerImages.size());
            return practiceId.toString();
        } catch (Exception e) {
            // 文件系统不参与数据库事务，批次失败时清理已经写完的页。
            for (String path : saved) {
                try {
                    fileStorageService.deleteStoredFile(path);
                } catch (IOException cleanupError) {
                    e.addSuppressed(cleanupError);
                }
            }
            log.error("练习上传失败，actorId={}, savedPages={}", userId, saved.size(), e);
            throw e;
        }
    }

    private List<PracticeImage> buildImageList(List<MultipartFile> files, String subDir, int imageType, List<String> saved) throws IOException {
        if (files == null || files.isEmpty()) {
            return Collections.emptyList();
        }
        List<PracticeImage> list = new ArrayList<>();
        for (MultipartFile file : files) {
            String path = fileStorageService.saveFile(file, subDir);
            saved.add(path);
            PracticeImage img = new PracticeImage();
            img.setImageType(imageType);
            img.setFilePath(path);
            img.setFileName(file.getOriginalFilename());
            img.setFileSize(file.getSize());
            list.add(img);
        }
        return list;
    }
}
