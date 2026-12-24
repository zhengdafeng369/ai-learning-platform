package com.ai.learning.modules.practice.assignment;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.billing.BillingService;
import com.ai.learning.modules.billing.NoticeController;
import com.ai.learning.modules.practice.service.PracticeAccess;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Runs only against a disposable MySQL schema supplied explicitly by the caller. */
@EnabledIfSystemProperty(named = "class.papers.test.jdbc", matches = ".+")
class ClassPaperAssignmentsTest {
    @AfterEach
    void clearIdentity() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void resumesDraftPublishesTracksSubmissionAndTargetsFavoriteNotice() throws Exception {
        var ds = new DriverManagerDataSource(System.getProperty("class.papers.test.jdbc"),
                System.getenv().getOrDefault("AILEARN_CLASS_PAPER_TEST_USER", "root"),
                System.getenv().getOrDefault("AILEARN_CLASS_PAPER_TEST_PASSWORD", ""));
        var db = new JdbcTemplate(ds);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        for (String file : List.of("sql/add_class_paper_assignments.sql", "sql/add_billing_and_notices.sql", "sql/add_study_review_attempt.sql")) {
            for (String statement : Files.readString(Path.of(file)).split(";")) {
                if (!statement.isBlank()) db.execute(statement);
            }
        }
        db.execute("CREATE TABLE t_user(id BIGINT PRIMARY KEY, tenant_id BIGINT, user_name VARCHAR(40), role VARCHAR(20), status INT, deleted INT)");
        db.execute("CREATE TABLE t_class(id BIGINT PRIMARY KEY, tenant_id BIGINT, class_name VARCHAR(40), deleted INT)");
        db.execute("CREATE TABLE t_practice(id BIGINT PRIMARY KEY, tenant_id BIGINT, student_code VARCHAR(32), status INT, deleted INT)");
        db.execute("CREATE TABLE t_question(id BIGINT PRIMARY KEY, exam_activity_id BIGINT, type INT, question_no INT, deleted INT)");
        db.execute("CREATE TABLE t_student_answer(exam_activity_id BIGINT, question_id BIGINT, student_code VARCHAR(32), is_correct BOOLEAN, grade_status VARCHAR(20), error_reason VARCHAR(200), student_answer VARCHAR(200))");
        db.execute("INSERT INTO t_practice VALUES (57,4,'8',3,0),(58,4,'8',2,0)");
        db.execute("INSERT INTO t_question VALUES (100,58,4,1,0),(101,58,4,2,0),(102,58,1,3,0)");
        db.execute("INSERT INTO t_student_answer VALUES (58,100,'8',1,'correct',NULL,'5'),(58,101,'8',NULL,'blank','未作答',NULL),(58,102,'8',0,'wrong','未作答',NULL)");
        db.execute("CREATE TABLE t_class_user(class_id BIGINT, tenant_id BIGINT, user_id BIGINT, role_type VARCHAR(30), status INT)");
        db.execute("CREATE TABLE t_teacher_student(teacher_code BIGINT,student_code BIGINT,org_code BIGINT,bind_status INT,start_time DATETIME,end_time DATETIME)");
        db.execute("INSERT INTO t_class VALUES (30,4,'数学 A 班',0),(31,5,'其他机构',0)");
        db.execute("INSERT INTO t_class_user VALUES (30,4,7,'ASSISTANT_TEACHER',1),(30,4,8,'STUDENT',1),(30,4,9,'STUDENT',1),(30,4,11,'ASSISTANT_TEACHER',1)");
        db.execute("INSERT INTO t_user VALUES (8,4,'学生甲','STUDENT',1,0),(9,4,'学生乙','STUDENT',1,0),(11,4,'本班助教','TEACHER',1,0)");
        db.execute("ALTER TABLE t_user ADD COLUMN user_no VARCHAR(32)");
        db.execute("ALTER TABLE t_practice ADD COLUMN user_id BIGINT, ADD COLUMN finish_time DATETIME, ADD COLUMN subject VARCHAR(48), ADD COLUMN failed_pages VARCHAR(500)");
        db.execute("ALTER TABLE t_question ADD COLUMN knowledge_point_id BIGINT");
        db.execute("ALTER TABLE t_student_answer ADD COLUMN knowledge_points JSON");
        db.execute("CREATE TABLE t_knowledge_point(id BIGINT PRIMARY KEY, name VARCHAR(80))");
        db.execute("UPDATE t_practice SET user_id=8,finish_time=NOW(),subject='JHighSchool_Math' WHERE id=58");
        db.update("UPDATE t_student_answer SET knowledge_points=? WHERE question_id=101", "[{\"name\":\"加法\"}]");
        var json = new ObjectMapper();
        var access = new PracticeAccess(db, new com.ai.learning.modules.teacherStudent.service.TeacherStudentScope(db));
        var service = new ClassPaperAssignments(db, json, access);
        identity(7, 4, "TEACHER");
        var state = json.readTree("""
            {"points":[],"checked":[],"blueprint":{"rows":[{"id":1,"type":"填空题","score":5}],
            "items":[{"id":1,"exercise":{"stem":"2+3 等于多少？","answer":"5","choices":[],"shape":{"steps":["secret-proof"]}}}]}}
            """);
        long id = Long.parseLong(service.save(null, new ClassPaperAssignments.Draft("草稿", state)));
        service.save(id, new ClassPaperAssignments.Draft("课堂试卷", state));
        assertEquals("课堂试卷", service.draft(id).title());
        assertThrows(BusinessException.class, () -> tx.executeWithoutResult(x -> service.publish(id, 31)));
        tx.executeWithoutResult(x -> service.publish(id, 30));
        assertThrows(BusinessException.class, () -> service.draft(id));
        assertEquals(2, service.submissions(id).size());
        identity(11, 4, "TEACHER");
        assertTrue(service.teacherPapers().stream().anyMatch(paper -> paper.id().equals(Long.toString(id))));
        assertEquals(2, service.submissions(id).size());
        identity(12, 4, "TEACHER");
        assertFalse(service.teacherPapers().stream().anyMatch(paper -> paper.id().equals(Long.toString(id))));
        assertTrue(service.submissions(id).isEmpty());

        identity(10, 4, "STUDENT");
        assertThrows(BusinessException.class, () -> service.studentQuestions(id));
        identity(8, 4, "STUDENT");
        assertTrue(service.hasPendingAssignmentForUpload());
        assertDoesNotThrow(() -> service.requirePendingAssignmentForUpload(id));
        String studentView = json.writeValueAsString(service.studentQuestions(id));
        assertFalse(studentView.contains("\"answer\""));
        assertFalse(studentView.contains("secret-proof"));
        tx.executeWithoutResult(x -> {
            assertEquals("课堂试卷", service.lockForUpload(id).title());
            service.markSubmitted(id, 57);
        });
        var submittedAt = db.queryForObject("SELECT submitted_at FROM t_class_paper_submission WHERE assignment_id=? AND student_id=8",
                java.sql.Timestamp.class, id);
        tx.executeWithoutResult(x -> {
            var failed = service.lockForUpload(id);
            assertEquals(57L, failed.previousPracticeId());
            service.markSubmitted(id, 58, failed.previousPracticeId());
        });
        assertEquals(submittedAt, db.queryForObject("SELECT submitted_at FROM t_class_paper_submission WHERE assignment_id=? AND student_id=8",
                java.sql.Timestamp.class, id));
        assertFalse(service.hasPendingAssignmentForUpload());
        assertThrows(BusinessException.class, () -> service.requirePendingAssignmentForUpload(id));
        assertThrows(BusinessException.class, () -> tx.executeWithoutResult(x -> service.lockForUpload(id)));
        identity(20, 4, "ADMIN");
        var report = service.reports("数学").get(0);
        assertEquals(2, report.assigned());
        assertEquals(1, report.submitted());
        assertEquals(1, report.completed());
        assertEquals(1, report.correct());
        assertEquals(1, report.wrong());
        identity(21, 5, "ADMIN");
        assertTrue(service.reports(null).isEmpty());
        identity(1, 0, "SUPER_ADMIN");
        assertEquals(1, service.reports(null).size());

        var review = new com.ai.learning.modules.practice.service.PracticeReview(db,
                new com.ai.learning.modules.practice.service.GradingFields(json), json);
        var student = new PracticeAccess.Account(8L, 4L, "STUDENT");
        var otherStudent = new PracticeAccess.Account(9L, 4L, "STUDENT");
        String topic = "[\"JHighSchool_Math\",\"加法\"]";
        var check = new com.ai.learning.modules.practice.service.PracticeReview.StudyCheck(topic, 58L, 101L, false, null, null);
        var saved = tx.execute(x -> review.saveStudyAttempt(student, check));
        assertFalse(saved.correct());
        assertEquals(saved, tx.execute(x -> review.saveStudyAttempt(student, check)));
        assertEquals(List.of(saved), review.studyProgress(student).get(topic));
        assertTrue(review.studyProgress(otherStudent).isEmpty());
        assertThrows(BusinessException.class, () -> tx.executeWithoutResult(x -> review.saveStudyAttempt(otherStudent, check)));


        identity(7, 4, "TEACHER");
        assertEquals(1, service.submissions(id).stream().filter(row -> row.submittedAt() != null).count());
        var bank = new TeacherQuestionBank(mock(com.ai.learning.modules.practice.SubjectAvailability.class), service, access, null, db, json, null, null, null, null, null);
        long favoriteId = Long.parseLong(bank.save(null, new TeacherQuestionBank.Save("运算", List.of("易错"),
                "GENERATED", null, null, json.readTree("""
                {"type":"填空题","stem":"2+3 等于多少？","answer":"5","choices":[]}
                """))));
        assertEquals(List.of("易错"), bank.list().get(0).tags());
        var due = LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1);
        long assigned = Long.parseLong(tx.execute(x -> service.assignFavorite(favoriteId, 8, "单题练习", due)));
        var billing = mock(BillingService.class);
        var notices = new NoticeController(db, billing);
        identity(9, 4, "STUDENT");
        when(billing.currentUser()).thenReturn(9L);
        assertTrue(notices.list().getData().isEmpty());
        assertThrows(BusinessException.class, () -> service.studentQuestions(assigned));
        identity(8, 4, "STUDENT");
        when(billing.currentUser()).thenReturn(8L);
        assertEquals(1, notices.list().getData().size());
        assertNotNull(service.studentPapers().get(0).dueAt());
        db.update("UPDATE t_class_paper_assignment SET due_at=? WHERE id=?", due.minusDays(2), assigned);
        assertThrows(BusinessException.class, () -> tx.executeWithoutResult(x -> service.lockForUpload(assigned)));
    }

    private void identity(long user, long tenant, String role) {
        TenantContext.setTenantId(tenant);
        TenantContext.setTenantName(role);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
