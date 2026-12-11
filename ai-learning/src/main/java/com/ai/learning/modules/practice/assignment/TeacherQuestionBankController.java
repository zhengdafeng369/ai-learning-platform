package com.ai.learning.modules.practice.assignment;

import com.ai.learning.framework.response.Result;
import com.ai.learning.modules.practice.service.PracticeAccess;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/practice/question-bank")
@RequiredArgsConstructor
public class TeacherQuestionBankController {
    private final TeacherQuestionBank bank;
    private final ClassPaperAssignments papers;

    public record Assignment(String title, LocalDateTime dueAt) {}

    @GetMapping
    public Result<List<TeacherQuestionBank.Favorite>> list() { return Result.success(bank.list()); }

    @GetMapping("/source/{practiceId}/{questionId}")
    public Result<TeacherQuestionBank.Source> source(@PathVariable long practiceId, @PathVariable long questionId) {
        return Result.success(bank.reference(practiceId, questionId));
    }

    @PostMapping("/recognize")
    public Result<JsonNode> recognize(@RequestParam MultipartFile photo, @RequestParam(defaultValue = "JHighSchool_Math") String subject) {
        return Result.success(bank.recognize(photo, subject));
    }

    @PostMapping("/recognize-many")
    public Result<JsonNode> recognizeMany(@RequestParam MultipartFile photo, @RequestParam(defaultValue = "JHighSchool_Math") String subject) {
        return Result.success(bank.recognizeMany(photo, subject));
    }

    @PostMapping("/photo-selection")
    public Result<List<String>> savePhotoSelection(@RequestBody List<TeacherQuestionBank.Save> commands) {
        return Result.success(bank.savePhotoSelection(commands));
    }

    @PostMapping
    public Result<String> save(@RequestBody TeacherQuestionBank.Save command) {
        return Result.success(bank.save(null, command));
    }

    @PutMapping("/{id}")
    public Result<String> update(@PathVariable long id, @RequestBody TeacherQuestionBank.Save command) {
        return Result.success(bank.save(id, command));
    }

    @DeleteMapping("/{id}")
    public Result<Void> remove(@PathVariable long id) {
        bank.remove(id);
        return Result.success();
    }

    @PostMapping("/figure")
    public Result<TeacherQuestionBank.Figure> figure(@RequestParam MultipartFile photo) {
        return Result.success(bank.prepareFigure(photo));
    }

    @GetMapping("/students")
    public Result<List<PracticeAccess.Student>> students() { return Result.success(papers.assignableStudents()); }

    public record BulkAssignment(String title, LocalDateTime dueAt, List<Long> studentIds) {}

    @PostMapping("/{favoriteId}/assign")
    public Result<String> assign(@PathVariable long favoriteId, @RequestBody BulkAssignment command) {
        return Result.success(papers.assignFavorite(favoriteId, command.studentIds(), command.title(), command.dueAt()));
    }

    @PostMapping("/{favoriteId}/assign/{studentId}")
    public Result<String> assign(@PathVariable long favoriteId, @PathVariable long studentId, @RequestBody Assignment command) {
        return Result.success(papers.assignFavorite(favoriteId, studentId, command.title(), command.dueAt()));
    }
}
