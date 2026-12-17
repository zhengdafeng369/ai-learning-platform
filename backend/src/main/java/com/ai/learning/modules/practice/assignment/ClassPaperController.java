package com.ai.learning.modules.practice.assignment;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 班级试卷/作业接口（路由前缀 /api/practice/assignments）。
 *
 * <p>教师端：保存与发布组卷草稿、查看交卷名单、查看班级报告；学生端：查看自己收到的试卷。
 * 角色与租户校验全部在 ClassPaperAssignments 内完成（按 TenantContext 判定），
 * 本类只做参数转发，因此不要在这里放宽或绕过那些校验。所有写操作成功与否都用业务异常表达。</p>
 */
@RestController
@RequestMapping("/api/practice/assignments")
@RequiredArgsConstructor
public class ClassPaperController {
    private final ClassPaperAssignments papers;
    private final PaperDocumentClient documents;
    private final com.ai.learning.framework.util.FileStorageService storage;

    /** 解析结果：大题分组 + 原卷存储路径（发布时回传）+ 原文件名。 */
    public record ParseResult(List<ClassPaperAssignments.ParsedGroup> groups, String stored, String name) {}

    /**
     * 班级作业统计报告，仅平台账号与机构管理员可调用；className 为班级名关键字，可空。
     */
    @GetMapping("/report")
    public Result<List<ClassPaperAssignments.ClassReport>> report(@RequestParam(required = false) String className) {
        return Result.success(papers.reports(className));
    }

    /**
     * 上传原生 PDF/Word 布置作业：解析题目并暂存原卷文件。
     *
     * <p>原卷用于学生打印（版式、图片不丢），结构化题目只用于批改与统计；解析失败会删除暂存文件。
     * 教师放弃发布时文件会残留，属于可接受的临时占用。</p>
     */
    @PostMapping("/parse-document")
    public Result<ParseResult> parseDocument(@RequestParam("file") MultipartFile file) throws java.io.IOException {
        if (file.getSize() > 20L * 1024 * 1024) throw new BusinessException("文件不能超过 20MB");
        String name = java.util.Objects.toString(file.getOriginalFilename(), "").toLowerCase();
        if (!name.endsWith(".pdf") && !name.endsWith(".docx")) {
            throw new BusinessException("仅支持原生 PDF 或 Word（.docx）试卷");
        }
        // 先解析再落盘：transferTo 会移走 multipart 临时文件，之后就无法再读取文件字节。
        var groups = documents.parse(file);
        String stored = storage.saveDocument(file, "assignments");
        return Result.success(new ParseResult(groups, stored, file.getOriginalFilename()));
    }

    /**
     * 用校对后的题目直接布置作业并发布到班级。
     *
     * @param title     作业名称
     * @param subject   学科编码，可空（默认初中数学）
     * @param classId   目标班级
     * @param dueAt     截止时间（ISO），可空
     * @param sourceName 原始文件名，仅用于追溯
     * @param stored     解析时暂存的原卷路径，学生打印原卷用
     * @param groups     校对后的大题
     * @return 新作业 ID
     */
    @PostMapping("/document")
    public Result<String> publishDocument(@RequestParam String title,
                                          @RequestParam(required = false) String subject,
                                          @RequestParam long classId,
                                          @RequestParam(required = false)
                                          @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME)
                                          LocalDateTime dueAt,
                                          @RequestParam(required = false) String sourceName,
                                          @RequestParam(required = false) String stored,
                                          @RequestBody List<ClassPaperAssignments.ParsedGroup> groups) {
        return Result.success(papers.importDocument(title, subject, classId, dueAt, sourceName, stored, groups));
    }

    /** 下载/预览原卷：PDF 内联打开可直接打印，Word 作为附件下载。教师、机构管理员与学生均可取本人可见的作业。 */
    @GetMapping("/{id}/document")
    public org.springframework.http.ResponseEntity<org.springframework.core.io.Resource> document(@PathVariable long id) {
        var document = papers.document(id);
        return storage.document(document.path(), document.name());
    }

    /** 学生认领作业，返回认领时间；认领是提交的前置条件。 */
    @PostMapping("/{id}/claim")
    public Result<String> claim(@PathVariable long id) {
        return Result.success(papers.claim(id));
    }

    /** 教师自己创建的作业列表（含未发布草稿）。 */
    @GetMapping("/teacher")
    public Result<List<ClassPaperAssignments.Summary>> teacher() { return Result.success(papers.teacherPapers()); }

    /** 当前教师可发布的班级下拉项。 */
    @GetMapping("/classes")
    public Result<List<ClassPaperAssignments.ClassOption>> classes() { return Result.success(papers.classes()); }

    /** 学生端：自己收到的已发布作业与交卷状态。 */
    @GetMapping("/mine")
    public Result<List<ClassPaperAssignments.Summary>> mine() { return Result.success(papers.studentPapers()); }

    /** 读取未发布草稿内容，已发布或非本人创建会抛业务异常。 */
    @GetMapping("/{id}/draft")
    public Result<ClassPaperAssignments.Draft> draft(@PathVariable long id) { return Result.success(papers.draft(id)); }

    /** 新建草稿并返回作业 ID。 */
    @PostMapping("/draft")
    public Result<String> create(@RequestBody ClassPaperAssignments.Draft draft) {
        return Result.success(papers.save(null, draft));
    }

    /** 覆盖保存已有草稿，仅未发布状态可改。 */
    @PutMapping("/{id}/draft")
    public Result<String> save(@PathVariable long id, @RequestBody ClassPaperAssignments.Draft draft) {
        return Result.success(papers.save(id, draft));
    }

    /**
     * 把草稿发布到指定班级并生成学生名单（事务内完成）。
     * 班级必须是本人在教班级、题位必须完整、班级必须有在读学生，否则抛业务异常且不产生任何名单。
     */
    @PostMapping("/{id}/publish")
    public Result<String> publish(@PathVariable long id, @RequestParam long classId) {
        papers.publish(id, classId);
        return Result.success("已发布");
    }

    /** 教师查看某份作业的交卷名单。 */
    @GetMapping("/{id}/submissions")
    public Result<List<ClassPaperAssignments.Submission>> submissions(@PathVariable long id) {
        return Result.success(papers.submissions(id));
    }

    /** 学生查看作业题目（已裁剪答案与过程信息）。 */
    @GetMapping("/{id}/questions")
    public Result<List<ClassPaperAssignments.Question>> questions(@PathVariable long id) {
        return Result.success(papers.studentQuestions(id));
    }
}
