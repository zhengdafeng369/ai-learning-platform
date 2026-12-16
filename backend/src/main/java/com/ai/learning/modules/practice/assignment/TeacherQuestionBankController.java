package com.ai.learning.modules.practice.assignment;

import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.practice.service.PracticeAccess;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 教师题库接口（路由前缀 /api/practice/question-bank）：收藏题的增删改查、拍照识题、题图处理，
 * 以及把收藏题分配给学生。
 *
 * <p>权限与成本：所有接口都在服务层按 TEACHER 角色 + 租户校验；/recognize 与 /recognize-many
 * 会调用视觉模型并消耗套餐额度与机构 AI 配额，且有 6 次 / 300 秒的限流，前端应做防抖并避免自动重试。
 * 分配动作（{@code /assign}）会在同一事务里创建作业、交卷名单与学生通知。</p>
 */
@RestController
@RequestMapping("/api/practice/question-bank")
@RequiredArgsConstructor
public class TeacherQuestionBankController {
    private final TeacherQuestionBank bank;
    private final ClassPaperAssignments papers;

    /** 单学生分配请求体：练习名称 1–90 字，deadline 必须是未来时间（北京时间）。 */
    public record Assignment(String title, LocalDateTime dueAt) {}

    /** 当前教师的收藏题列表。 */
    @GetMapping
    public Result<List<TeacherQuestionBank.Favorite>> list() { return Result.success(bank.list()); }

    /**
     * 从学生批改卷中取一题，转成可直接收藏的试题对象（含选项拆分结果）。
     * 需要对该练习有读权限，原卷无批改结果或不存在该题时抛业务异常。
     */
    @GetMapping("/source/{practiceId}/{questionId}")
    public Result<TeacherQuestionBank.Source> source(@PathVariable long practiceId, @PathVariable long questionId) {
        return Result.success(bank.reference(practiceId, questionId));
    }

    /**
     * 单题拍照识别（会消耗 AI 额度并受限流），subject 默认高中数学。
     */
    @PostMapping("/recognize")
    public Result<JsonNode> recognize(@RequestParam MultipartFile photo, @RequestParam(defaultValue = "JHighSchool_Math") String subject) {
        return Result.success(bank.recognize(photo, subject));
    }

    /**
     * 一张照片识别多道题，返回题目数组；失败与计费口径同单题识别。
     */
    @PostMapping("/recognize-many")
    public Result<JsonNode> recognizeMany(@RequestParam MultipartFile photo, @RequestParam(defaultValue = "JHighSchool_Math") String subject) {
        return Result.success(bank.recognizeMany(photo, subject));
    }

    /**
     * 批量收藏拍照识别结果（1–180 条，整批事务，仅支持 PHOTO 来源）。
     */
    @PostMapping("/photo-selection")
    public Result<List<String>> savePhotoSelection(@RequestBody List<TeacherQuestionBank.Save> commands) {
        return Result.success(bank.savePhotoSelection(commands));
    }

    /** 新增收藏题，返回收藏 ID。 */
    @PostMapping
    public Result<String> save(@RequestBody TeacherQuestionBank.Save command) {
        return Result.success(bank.save(null, command));
    }

    /** 更新已有收藏题（来源不可改），返回收藏 ID。 */
    @PutMapping("/{id}")
    public Result<String> update(@PathVariable long id, @RequestBody TeacherQuestionBank.Save command) {
        return Result.success(bank.save(id, command));
    }

    /** 删除收藏题；作业中的题目副本不受影响。 */
    @DeleteMapping("/{id}")
    public Result<Void> remove(@PathVariable long id) {
        bank.remove(id);
        return Result.success();
    }

    /**
     * 上传题图并返回规范化后的 data URI 与尺寸（仅 JPEG，≤3200×3200、≤500KB）。
     */
    @PostMapping("/figure")
    public Result<TeacherQuestionBank.Figure> figure(@RequestParam MultipartFile photo) {
        return Result.success(bank.prepareFigure(photo));
    }

    /** 可分配练习的学生（教师直接管理 ∪ 任教班级在读学生）。 */
    @GetMapping("/students")
    public Result<List<PracticeAccess.Student>> students() { return Result.success(papers.assignableStudents()); }

    /** 批量分配请求体：名称、截止时间与收件学生列表，空名单会被拒绝。 */
    public record BulkAssignment(String title, LocalDateTime dueAt, List<Long> studentIds) {}

    /** 把收藏题分配给多名学生，生成一份共享同一截止时间的作业并逐个下发通知。 */
    @PostMapping("/{favoriteId}/assign")
    public Result<String> assign(@PathVariable long favoriteId, @RequestBody BulkAssignment command) {
        return Result.success(papers.assignFavorite(favoriteId, command.studentIds(), command.title(), command.dueAt()));
    }

    /** 把收藏题分配给单个学生。 */
    @PostMapping("/{favoriteId}/assign/{studentId}")
    public Result<String> assign(@PathVariable long favoriteId, @PathVariable long studentId, @RequestBody Assignment command) {
        return Result.success(papers.assignFavorite(favoriteId, studentId, command.title(), command.dueAt()));
    }
}
