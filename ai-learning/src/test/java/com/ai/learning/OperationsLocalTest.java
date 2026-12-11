package com.ai.learning;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.util.JwtUtil;
import com.ai.learning.modules.billing.BillingService;
import com.ai.learning.modules.billing.CooperationRegistration;
import com.ai.learning.modules.billing.CooperationService;
import com.ai.learning.modules.billing.RechargeService;
import com.ai.learning.modules.classes.dto.ClassCreateDTO;
import com.ai.learning.modules.classes.service.ClassService;
import com.ai.learning.modules.course.dto.CourseScheduleDTO;
import com.ai.learning.modules.course.service.CourseScheduleService;
import com.ai.learning.modules.course.service.LessonHistory;
import com.ai.learning.modules.course.service.MonthlyTeachingPayroll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@EnabledIfSystemProperty(named = "ailearn.operations.local", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
@Transactional
class OperationsLocalTest {
    @Autowired JdbcTemplate db;
    @Autowired BillingService billing;
    @Autowired com.ai.learning.modules.teacher.service.TeacherService teachers;
    @Autowired com.ai.learning.modules.billing.RechargeService recharge;
    @Autowired MockMvc http;
    @Autowired CooperationRegistration registrations;
    @org.springframework.boot.test.mock.mockito.MockBean
    com.ai.learning.modules.auth.service.PhoneChallenges phoneChallenges;
    @Autowired CooperationService cooperation;
    @Autowired org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder passwordEncoder;
    @Autowired JwtUtil jwt;
    @Autowired com.ai.learning.modules.auth.service.AuthSessions authSessions;
    @Autowired com.ai.learning.modules.practice.service.PracticeReview review;
    @Autowired ClassService classes;
    @Autowired CourseScheduleService courses;
    @Autowired LessonHistory history;
    @Autowired MonthlyTeachingPayroll payroll;

    @Test
    void verifiesBillingCourseConflictCompletionAndSettlement() throws Exception {
        temporary("sql/add_billing_and_notices.sql");
        db.execute("ALTER TABLE t_access_payment ADD COLUMN package_json JSON NULL");
        temporary("sql/add_teacher_monthly_settlement.sql");
        long tenant = db.queryForObject("SELECT id FROM t_tenant WHERE status = 1 AND deleted = 0 LIMIT 1", Long.class);
        long admin = createUser(tenant, "ADMIN", 0);
        long teacher = createUser(tenant, "TEACHER", 0);
        long learner = createUser(tenant, "STUDENT", 30);
        long fresh = createUser(tenant, "STUDENT", 0);
        long otherTeacher = createUser(tenant, "TEACHER", 0);
        String token = jwt.createToken(learner, tenant, "STUDENT");
        String adminToken = jwt.createToken(admin, tenant, "ADMIN");
        authenticateTestUser(token, learner);
        authenticateTestUser(adminToken, admin);
        try {
            identity(admin, tenant, "ADMIN");
            billing.savePolicy("STUDENT", new BillingService.Policy(true, 7, new BigDecimal("100.00"), 80));
            assertTrue(billing.access(fresh, tenant, "STUDENT").allowed());
            assertFalse(billing.access(learner, tenant, "STUDENT").allowed());
            http.perform(get("/api/course/schedule/mine").param("from", LocalDate.now().toString())
                    .param("to", LocalDate.now().toString()).header("Authorization", "Bearer " + token))
                    .andExpect(status().is(402)).andExpect(jsonPath("$.code").value(402));
            http.perform(get("/api/billing/me").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.allowed").value(false));
            http.perform(post("/api/notices").contentType("application/json").header("Authorization", "Bearer " + adminToken)
                    .content("{\"title\":\"local test\",\"body\":\"notice\",\"audience\":\"STUDENT\"}"))
                    .andExpect(status().isOk());
            String notice = db.queryForObject("SELECT CAST(MAX(id) AS CHAR) FROM t_system_notice", String.class);
            http.perform(put("/api/notices/{id}/read", notice).header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());
            http.perform(get("/api/notices").header("Authorization", "Bearer " + token))
                    .andExpect(jsonPath("$.data[0].read").value(true));
            identity(admin, tenant, "ADMIN");
            db.update("""
                    INSERT INTO t_institution_wallet (tenant_id,balance) VALUES (?,500)
                    ON DUPLICATE KEY UPDATE balance=500
                    """, tenant);
            billing.recordPayment("STUDENT", learner, new BillingService.PaymentCommand("test-payment", 1));
            billing.recordPayment("STUDENT", learner, new BillingService.PaymentCommand("test-payment", 1));
            assertEquals(1, billing.payments().size());
            assertEquals(new BigDecimal("80.00"), billing.payments().get(0).amount());
            assertTrue(billing.access(learner, tenant, "STUDENT").allowed());
            billing.setExempt("STUDENT", learner, true);
            assertTrue(billing.targets("STUDENT", "").stream().anyMatch(row -> row.id().equals("" + learner) && row.exempt()));

            LocalDate tomorrow = LocalDate.now().plusDays(1);
            ClassCreateDTO course = new ClassCreateDTO();
            course.setClassName("课程-" + UUID.randomUUID());
            course.setAssistantTeacherId("" + teacher);
            course.setAssistantTeacherHourlyRate(new BigDecimal("120.50"));
            course.setStudentIds(List.of("" + learner, "" + fresh));
            course.setStartDate(tomorrow.toString());
            course.setEndDate(tomorrow.toString());
            var slot = new ClassCreateDTO.WeekDayTime();
            slot.setWeekDay(tomorrow.getDayOfWeek().getValue());
            slot.setStartTime("09:00");
            slot.setEndTime("10:00");
            course.setWeekDays(List.of(slot));
            classes.addClassWithDetails(course);
            var clash = schedule(tomorrow, otherTeacher, learner, "09:30", "10:30");
            assertThrows(BusinessException.class, () -> courses.add(clash));
            var teacherClash = schedule(tomorrow, teacher, null, "09:30", "10:30");
            assertThrows(BusinessException.class, () -> courses.add(teacherClash));
            var adjacent = schedule(tomorrow, teacher, learner, "10:00", "11:00");
            courses.add(adjacent);
            identity(learner, tenant, "STUDENT");
            assertEquals(2, history.mine(tomorrow, tomorrow, false).size());

            identity(admin, tenant, "ADMIN");
            LocalDate prior = YearMonth.now().minusMonths(1).atEndOfMonth();
            long historicalClass = classes.pageQuery(1, 10, course.getClassName(), null, null).getRecords().get(0).getId();
            var past = schedule(prior, teacher, null, "09:00", "10:00");
            past.setClassId(historicalClass);
            courses.add(past);
            Long lesson = db.queryForObject("SELECT id FROM t_course_schedule WHERE class_id=? AND plan_date=?",
                    Long.class, historicalClass, prior);
            var action = new CourseScheduleDTO();
            action.setId(lesson);
            action.setOperateType("START");
            identity(otherTeacher, tenant, "TEACHER");
            assertThrows(BusinessException.class, () -> courses.getDetail(lesson));
            assertThrows(BusinessException.class, () -> courses.update(action));
            identity(teacher, tenant, "TEACHER");
            courses.update(action);
            action.setOperateType("COMPLETE");
            courses.update(action);
            courses.update(action);
            // Payroll uses the actual teaching date. Backdate this historical fixture accordingly.
            db.update("UPDATE t_class_record SET actual_start_time=?, actual_end_time=? WHERE schedule_id=?",
                    prior.atTime(9, 0), prior.atTime(10, 0), lesson);
            identity(learner, tenant, "STUDENT");
            assertEquals(1, history.mine(prior, prior, true).size());

            identity(admin, tenant, "ADMIN");
            assertEquals(1, history.institution(prior, prior).stream()
                    .filter(item -> item.id().equals(lesson.toString())).count());
            String month = YearMonth.from(prior).toString();
            var row = payroll.statement(month).stream().filter(item -> item.teacherId().equals("" + teacher)).findFirst().orElseThrow();
            assertEquals(1, row.courseCount());
            assertEquals(new BigDecimal("120.50"), row.courseSalary());
            payroll.settle(month, teacher);
            payroll.settle(month, teacher);
            assertNotNull(payroll.statement(month).stream().filter(item -> item.teacherId().equals("" + teacher))
                    .findFirst().orElseThrow().settledAt());

            ClassCreateDTO overlapping = new ClassCreateDTO();
            overlapping.setClassName("待增员-" + UUID.randomUUID());
            overlapping.setAssistantTeacherId("" + otherTeacher);
            overlapping.setAssistantTeacherHourlyRate(new BigDecimal("99"));
            overlapping.setStartDate(tomorrow.toString());
            overlapping.setEndDate(tomorrow.toString());
            overlapping.setWeekDays(List.of(slot));
            identity(admin, 0, "SUPER_ADMIN");
            classes.addClassWithDetails(overlapping);
            ClassCreateDTO rosterOnly = new ClassCreateDTO();
            rosterOnly.setId(classes.pageQuery(1, 10, overlapping.getClassName(), null, null).getRecords().get(0).getId());
            assertEquals(tenant, classes.getById(rosterOnly.getId()).getTenantId());
            rosterOnly.setStudentIds(List.of("" + learner));
            assertThrows(BusinessException.class, () -> classes.updateClassWithDetails(rosterOnly));
        } finally {
            List.of(token, adminToken).forEach(authSessions::revoke);
            SecurityContextHolder.clearContext();
            TenantContext.clear();
            for (String table : List.of("t_access_policy", "t_access_exemption", "t_access_payment",
                    "t_system_notice", "t_system_notice_read", "t_teacher_monthly_settlement")) {
                db.execute("DROP TEMPORARY TABLE IF EXISTS " + table);
            }
        }
    }

    @Test
    void enforcesInstitutionTeacherAndStudentScope() throws Exception {
        long tenant = db.queryForObject("SELECT id FROM t_tenant WHERE status=1 AND deleted=0 LIMIT 1", Long.class);
        long otherTenant = db.queryForObject("SELECT MAX(id)+1 FROM t_tenant", Long.class);
        long platform = createUser(0, "SUPER_ADMIN", 0);
        long admin = createUser(tenant, "ADMIN", 0);
        long teacher = createUser(tenant, "TEACHER", 0);
        long ownStudent = createUser(tenant, "STUDENT", 0);
        long otherStudent = createUser(tenant, "STUDENT", 0);
        long externalStudent = createUser(otherTenant, "STUDENT", 0);
        db.update("""
                INSERT INTO t_teacher_student (teacher_code, student_code, org_code, bind_status)
                VALUES (?, ?, ?, 1), (?, ?, ?, 1)
                """, teacher, ownStudent, tenant, teacher, externalStudent, otherTenant);
        var keys = new java.util.ArrayList<String>();
        try {
            String superAuth = testSession(platform, 0, "SUPER_ADMIN", keys);
            String adminAuth = testSession(admin, tenant, "ADMIN", keys);
            String teacherAuth = testSession(teacher, tenant, "TEACHER", keys);
            String studentAuth = testSession(ownStudent, tenant, "STUDENT", keys);
            http.perform(get("/api/saas/tenant/page").header("Authorization", superAuth)).andExpect(status().isOk());
            http.perform(get("/api/saas/tenant/page").header("Authorization", adminAuth)).andExpect(status().isForbidden());
            http.perform(get("/api/student/{id}", ownStudent).header("Authorization", adminAuth)).andExpect(status().isOk());
            http.perform(get("/api/student/{id}", externalStudent).header("Authorization", adminAuth)).andExpect(status().isBadRequest());
            http.perform(get("/api/student/{id}", ownStudent).header("Authorization", teacherAuth)).andExpect(status().isOk());
            http.perform(get("/api/student/{id}", otherStudent).header("Authorization", teacherAuth)).andExpect(status().isBadRequest());
            http.perform(get("/api/student/{id}", externalStudent).header("Authorization", teacherAuth)).andExpect(status().isBadRequest());
            http.perform(get("/api/student/page").header("Authorization", studentAuth)).andExpect(status().isForbidden());
            http.perform(get("/api/finance/fee/page").header("Authorization", teacherAuth)).andExpect(status().isForbidden());
            http.perform(get("/api/practice/weekly-study").header("Authorization", studentAuth))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
            http.perform(get("/api/practice/weekly-study").param("studentId", "" + otherStudent).header("Authorization", studentAuth))
                    .andExpect(jsonPath("$.msg").value("无权查看该学生"));
        } finally {
            keys.forEach(authSessions::revoke);
        }
    }

    @Test
    void schedulesWrongAnswersAndRejectsDuplicateOrOtherStudentSubmission() {
        long tenant = db.queryForObject("SELECT id FROM t_tenant WHERE status=1 AND deleted=0 LIMIT 1", Long.class);
        long id = createUser(tenant, "STUDENT", 0);
        completedWrongQuestion(tenant, id, 880301L, 880302L);
        var account = new com.ai.learning.modules.practice.service.PracticeAccess.Account(id, tenant, "STUDENT");
        var task = review.list(account, "due", 1).records().get(0);
        long practice = Long.parseLong(task.practiceId());
        long question = Long.parseLong(task.questionId());
        var another = new com.ai.learning.modules.practice.service.PracticeAccess.Account(-1L, tenant, "STUDENT");
        assertThrows(BusinessException.class, () -> review.submit(another, practice, question,
                new com.ai.learning.modules.practice.service.PracticeReview.Check(true, task.attempts())));
        review.submit(account, practice, question,
                new com.ai.learning.modules.practice.service.PracticeReview.Check(true, task.attempts()));
        assertEquals(task.attempts() + 1, db.queryForObject(
                "SELECT attempts FROM t_practice_review WHERE user_id=? AND practice_id=? AND question_id=?",
                Integer.class, id, practice, question));
        assertThrows(BusinessException.class, () -> review.submit(account, practice, question,
                new com.ai.learning.modules.practice.service.PracticeReview.Check(true, task.attempts())));
    }

    @Test
    void confirmsRechargeOnlyOnceAfterScopeAndAmountValidation() {
        long tenant = db.queryForObject("SELECT id FROM t_tenant WHERE status=1 AND deleted=0 LIMIT 1", Long.class);
        long admin = createUser(tenant, "ADMIN", 0);
        long student = createUser(tenant, "STUDENT", 0);
        long anotherStudent = createUser(tenant, "STUDENT", 0);
        long otherTenant = db.queryForObject("SELECT MAX(id)+1 FROM t_tenant", Long.class);
        long outside = createUser(otherTenant, "ADMIN", 0);
        var price = new BigDecimal("216.00");
        var reference = java.util.UUID.randomUUID().toString();
        try {
            identity(admin, tenant, "ADMIN");
            billing.savePolicy("STUDENT", new BillingService.Policy(true, 0, new BigDecimal("100.00"), 80));
            recharge.publishPlans("STUDENT", new com.ai.learning.modules.billing.RechargeService.Publication(List.of(1, 3, 6), java.util.Map.of(3, 90, 6, 80)));
            recharge.saveContact(new com.ai.learning.modules.billing.RechargeService.Contact("测试收费", "", "billing@example.org"));
            identity(student, tenant, "STUDENT");
            assertEquals(List.of(1, 3, 6), recharge.mine().quote().plans().stream()
                    .map(com.ai.learning.modules.billing.RechargeService.Plan::months).toList());
            assertEquals("billing@example.org", recharge.mine().contact().email());
            assertEquals(0, price.compareTo(recharge.mine().quote().plans().get(1).amount()));
            assertThrows(BusinessException.class, () -> recharge.submit(
                    new com.ai.learning.modules.billing.RechargeService.Submission(reference, BigDecimal.ONE, 3)));
            assertThrows(BusinessException.class, () -> recharge.submit(
                    new com.ai.learning.modules.billing.RechargeService.Submission(reference, price, 12)));
            var submission = new com.ai.learning.modules.billing.RechargeService.Submission(reference, price, 3);
            recharge.submit(submission);
            recharge.submit(submission);
            assertEquals(1, recharge.mine().orders().size());
            var id = UUID.fromString(recharge.mine().orders().get(0).id());
            var approve = new com.ai.learning.modules.billing.RechargeService.Decision(true, price);
            assertThrows(BusinessException.class, () -> recharge.decide(id, approve));
            identity(outside, otherTenant, "ADMIN");
            assertTrue(recharge.pending().isEmpty());
            assertThrows(BusinessException.class, () -> recharge.decide(id, approve));
            identity(admin, tenant, "ADMIN");
            assertThrows(BusinessException.class, () -> recharge.decide(id,
                    new com.ai.learning.modules.billing.RechargeService.Decision(true, BigDecimal.ONE)));
            long platform = createUser(0, "SUPER_ADMIN", 0);
            String walletReference = UUID.randomUUID().toString();
            db.update("""
                    INSERT INTO t_institution_wallet (tenant_id,balance) VALUES (?,0)
                    ON DUPLICATE KEY UPDATE balance=0
                    """, tenant);
            db.execute("SAVEPOINT before_failed_approval");
            assertThrows(BusinessException.class, () -> recharge.decide(id, approve));
            db.execute("ROLLBACK TO SAVEPOINT before_failed_approval");
            db.execute("RELEASE SAVEPOINT before_failed_approval");
            assertTrue(recharge.pending().stream().anyMatch(o -> o.id().equals(id.toString())));
            var topup = new com.ai.learning.modules.billing.RechargeService.Topup(walletReference, new BigDecimal("300.00"));
            recharge.submitWalletTopup(topup);
            var topupId = UUID.fromString(recharge.mine().orders().stream()
                    .filter(o -> walletReference.equals(o.reference())).findFirst().orElseThrow().id());
            assertThrows(BusinessException.class, () -> recharge.decide(topupId,
                    new com.ai.learning.modules.billing.RechargeService.Decision(true, topup.amount())));
            identity(platform, 0, "SUPER_ADMIN");
            var credit = new com.ai.learning.modules.billing.RechargeService.Decision(true, topup.amount());
            recharge.decide(topupId, credit);
            recharge.decide(topupId, credit);
            identity(admin, tenant, "ADMIN");
            assertEquals(0, new BigDecimal("300.00").compareTo(recharge.reviewBalance()));
            recharge.decide(id, approve);
            recharge.decide(id, approve);
            assertEquals(0, new BigDecimal("84.00").compareTo(recharge.reviewBalance()));
            assertEquals(1L, db.queryForObject(
                    "SELECT COUNT(*) FROM t_access_payment WHERE target_id=? AND reference=?", Long.class, student, reference));
            assertEquals(LocalDate.now().plusMonths(3).minusDays(1), db.queryForObject(
                    "SELECT valid_until FROM t_access_payment WHERE target_id=? AND reference=?", LocalDate.class, student, reference));
            identity(anotherStudent, tenant, "STUDENT");
            recharge.submit(submission);
            var duplicate = UUID.fromString(recharge.mine().orders().get(0).id());
            identity(admin, tenant, "ADMIN");
            assertThrows(BusinessException.class, () -> recharge.decide(duplicate, approve));
            assertEquals(0L, db.queryForObject(
                    "SELECT COUNT(*) FROM t_access_payment WHERE target_id=? AND reference=?", Long.class, anotherStudent, reference));
        } finally {
            TenantContext.clear();
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void approvesCooperationAndTracksMonthsAndFirstPaymentSeparately() {
        long platform = createUser(0, "SUPER_ADMIN", 0);
        String deepName = "deep-" + UUID.randomUUID();
        String generalName = "general-" + UUID.randomUUID();
        registrations.apply(application(deepName, "DEEP", "19990000001"));
        registrations.apply(application(generalName, "GENERAL", "19990000002"));
        assertEquals(0L, db.queryForObject("SELECT COUNT(*) FROM t_user WHERE user_name IN (?,?)",
                Long.class, deepName, generalName));
        Long packageId = db.queryForObject("SELECT id FROM t_package WHERE status=1 LIMIT 1", Long.class);
        try {
            identity(platform, 0, "SUPER_ADMIN");
            for (String audience : List.of("INSTITUTION", "STUDENT")) {
                billing.savePolicy(audience, new BillingService.Policy(true, 0, new BigDecimal("100"), 100));
                recharge.publishPlans(audience, new RechargeService.Publication(List.of(1, 3), null));
            }
            var applications = registrations.queue();
            for (var row : applications.stream().filter(row -> List.of(deepName, generalName).contains(row.adminName())).toList()) {
                registrations.review(UUID.fromString(row.id()), new CooperationRegistration.Review(true,
                        row.intention(), packageId, new CooperationService.Terms(new BigDecimal("20"), 10, 15)), platform);
            }
            long deep = accountField(deepName, true);
            long general = accountField(generalName, true);
            long deepAdmin = accountField(deepName, false);
            long generalAdmin = accountField(generalName, false);
            assertTrue(passwordEncoder.matches("Cooperation-test-2026", db.queryForObject(
                    "SELECT password FROM t_user WHERE id=?", String.class, deepAdmin)));
            long deepStudent = createUser(deep, "STUDENT", 0);
            long generalStudent = createUser(general, "STUDENT", 0);
            assertTrue(billing.access(deepAdmin, deep, "ADMIN").allowed());
            assertFalse(billing.access(generalAdmin, general, "ADMIN").allowed());
            assertFalse(billing.access(generalStudent, general, "STUDENT").allowed());
            LocalDate oldExpiry = LocalDate.now().plusDays(21);
            db.update("""
                    INSERT INTO t_access_payment (audience,target_id,tenant_id,amount,valid_from,valid_until,reference,recorded_by)
                    VALUES ('STUDENT',?,?,100,?,?,?,?)
                    """, deepStudent, deep, LocalDate.now(), oldExpiry, UUID.randomUUID().toString(), platform);
            identity(deepAdmin, deep, "ADMIN");
            assertEquals(oldExpiry, rechargeMembershipOf(deepStudent, deep));
            identity(deepAdmin, deep, "ADMIN");
            var purchase = new RechargeService.MonthPurchase(UUID.randomUUID().toString(), 4, new BigDecimal("80"));
            recharge.purchaseMonths(purchase);
            UUID purchaseId = UUID.fromString(recharge.mine().orders().get(0).id());
            assertThrows(BusinessException.class, () -> recharge.decide(purchaseId, new RechargeService.Decision(true, purchase.quotedAmount())));
            identity(platform, 0, "SUPER_ADMIN");
            recharge.decide(purchaseId, new RechargeService.Decision(true, purchase.quotedAmount()));
            recharge.decide(purchaseId, new RechargeService.Decision(true, purchase.quotedAmount()));
            identity(deepAdmin, deep, "ADMIN");
            assertEquals(4, cooperation.overview().setting().studentMonths());
            assertThrows(BusinessException.class, () -> cooperation.grant(new CooperationService.Grant(UUID.randomUUID(), generalStudent, 1), deepAdmin));
            var grant = new CooperationService.Grant(UUID.randomUUID(), deepStudent, 2);
            cooperation.grant(grant, deepAdmin);
            cooperation.grant(grant, deepAdmin);
            assertEquals(2, cooperation.overview().setting().studentMonths());
            assertEquals(oldExpiry.plusDays(1), cooperation.overview().grants().get(0).from());
            assertEquals(oldExpiry.plusDays(1).plusMonths(2).minusDays(1), rechargeMembershipOf(deepStudent, deep));

            String code = cooperation.setting(general).inviteCode();
            identity(generalStudent, general, "STUDENT");
            assertEquals(new BigDecimal("90.00"), recharge.inviteQuote(code, 1).amount());
            recharge.submit(new RechargeService.Submission(UUID.randomUUID().toString(), new BigDecimal("90"), 1, code));
            UUID studentOrder = UUID.fromString(recharge.mine().orders().get(0).id());
            identity(generalAdmin, general, "ADMIN");
            assertFalse(recharge.pending().stream().anyMatch(order -> order.id().equals(studentOrder.toString())));
            assertThrows(BusinessException.class, () -> billing.setExempt("STUDENT", generalStudent, true));
            assertThrows(BusinessException.class, () -> cooperation.settleRebate(studentOrder, generalAdmin));
            recharge.submit(new RechargeService.Submission(UUID.randomUUID().toString(), new BigDecimal("100"), 1));
            UUID subscription = UUID.fromString(recharge.mine().orders().get(0).id());
            identity(platform, 0, "SUPER_ADMIN");
            recharge.decide(subscription, new RechargeService.Decision(true, new BigDecimal("100")));
            recharge.decide(studentOrder, new RechargeService.Decision(true, new BigDecimal("90")));
            assertTrue(billing.access(generalAdmin, general, "ADMIN").allowed());
            assertTrue(billing.access(generalStudent, general, "STUDENT").allowed());
            assertEquals(new BigDecimal("13.50"), cooperation.pendingRebates().stream()
                    .filter(row -> row.orderId().equals(studentOrder.toString())).findFirst().orElseThrow().reward());
            cooperation.settleRebate(studentOrder, platform);
            identity(generalAdmin, general, "ADMIN");
            assertEquals("SETTLED", cooperation.overview().rebates().get(0).status());
            identity(generalStudent, general, "STUDENT");
            assertThrows(BusinessException.class, () -> recharge.inviteQuote(code, 1));
        } finally {
            TenantContext.clear();
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void changesCooperationWithoutRepricingPendingOrdersOrResettingMembership() {
        long tenant = db.queryForObject("SELECT id FROM t_tenant WHERE status=1 AND deleted=0 LIMIT 1", Long.class);
        long platform = createUser(0, "SUPER_ADMIN", 0);
        long admin = createUser(tenant, "ADMIN", 0);
        long student = createUser(tenant, "STUDENT", 0);
        long teacher = createUser(tenant, "TEACHER", 0);
        LocalDate teacherEnd = LocalDate.now().plusDays(45);
        db.update("""
                INSERT INTO t_access_payment (audience,target_id,tenant_id,amount,valid_from,valid_until,reference,recorded_by)
                VALUES ('TEACHER',?,?,100,?,?,?,?)
                """, teacher, tenant, LocalDate.now(), teacherEnd, UUID.randomUUID().toString(), platform);
        var deepTerms = new CooperationService.Terms(new BigDecimal("20"), 0, 0);
        var generalTerms = new CooperationService.Terms(BigDecimal.ZERO, 10, 15);
        try {
            identity(admin, tenant, "ADMIN");
            billing.savePolicy("STUDENT", new BillingService.Policy(true, 0, new BigDecimal("60"), 100));
            recharge.publishPlans("STUDENT", new RechargeService.Publication(List.of(1), null));
            identity(student, tenant, "STUDENT");
            var legacy = new RechargeService.Submission(UUID.randomUUID().toString(), new BigDecimal("60"), 1);
            recharge.submit(legacy);
            UUID legacyOrder = UUID.fromString(recharge.mine().orders().get(0).id());

            identity(platform, 0, "SUPER_ADMIN");
            for (String audience : List.of("INSTITUTION", "STUDENT")) {
                billing.savePolicy(audience, new BillingService.Policy(true, 0, new BigDecimal("100"), 100));
                recharge.publishPlans(audience, new RechargeService.Publication(List.of(1), null));
            }
            cooperation.change(tenant, new CooperationService.Change("DEEP", deepTerms));
            assertEquals("DEEP", cooperation.settings(List.of(tenant)).get(tenant).mode());
            identity(admin, tenant, "ADMIN");
            assertTrue(recharge.mine().wallet().topupAllowed());
            db.update("""
                    INSERT INTO t_institution_wallet (tenant_id,balance) VALUES (?,0)
                    ON DUPLICATE KEY UPDATE balance=0
                    """, tenant);
            var funds = new RechargeService.Topup(UUID.randomUUID().toString(), new BigDecimal("100"));
            recharge.submitWalletTopup(funds);
            UUID walletOrder = UUID.fromString(recharge.mine().orders().stream()
                    .filter(row -> funds.reference().equals(row.reference())).findFirst().orElseThrow().id());
            var purchase = new RechargeService.MonthPurchase(UUID.randomUUID().toString(), 4, new BigDecimal("80"));
            recharge.purchaseMonths(purchase);
            UUID purchaseOrder = UUID.fromString(recharge.mine().orders().stream()
                    .filter(row -> purchase.reference().equals(row.reference())).findFirst().orElseThrow().id());

            identity(platform, 0, "SUPER_ADMIN");
            cooperation.change(tenant, new CooperationService.Change("GENERAL", generalTerms));
            assertEquals(teacherEnd, billing.access(teacher, tenant, "TEACHER").validUntil());
            var code = cooperation.setting(tenant).inviteCode();
            recharge.decide(walletOrder, new RechargeService.Decision(true, new BigDecimal("100")));
            recharge.decide(legacyOrder, new RechargeService.Decision(true, new BigDecimal("60")));
            recharge.decide(purchaseOrder, new RechargeService.Decision(true, new BigDecimal("80")));
            assertEquals(4, cooperation.setting(tenant).studentMonths());
            identity(admin, tenant, "ADMIN");
            var oldWallet = recharge.mine().wallet();
            assertEquals(new BigDecimal("40.00"), oldWallet.balance());
            assertFalse(oldWallet.topupAllowed());
            assertEquals(new BigDecimal("-60.00"), db.queryForObject(
                    "SELECT amount FROM t_institution_wallet_entry WHERE tenant_id=? AND reference=?",
                    BigDecimal.class, tenant, legacy.reference()));
            var end = billing.access(student, tenant, "STUDENT").validUntil();
            assertEquals(LocalDate.now().plusMonths(1).minusDays(1), end);
            long referred = createUser(tenant, "STUDENT", 0);
            identity(referred, tenant, "STUDENT");
            recharge.submit(new RechargeService.Submission(UUID.randomUUID().toString(), new BigDecimal("90"), 1, code));
            UUID referral = UUID.fromString(recharge.mine().orders().get(0).id());
            identity(platform, 0, "SUPER_ADMIN");
            cooperation.change(tenant, new CooperationService.Change("DEEP", deepTerms));
            assertEquals(end, billing.access(student, tenant, "STUDENT").validUntil());
            recharge.decide(referral, new RechargeService.Decision(true, new BigDecimal("90")));
            assertTrue(billing.access(referred, tenant, "STUDENT").allowed());
            assertEquals(new BigDecimal("13.50"), cooperation.pendingRebates().stream()
                    .filter(row -> row.orderId().equals(referral.toString())).findFirst().orElseThrow().reward());
            identity(admin, tenant, "ADMIN");
            assertThrows(BusinessException.class, () -> cooperation.change(tenant, new CooperationService.Change("GENERAL", generalTerms)));
            cooperation.grant(new CooperationService.Grant(UUID.randomUUID(), student, 1), admin);
            var extended = billing.access(student, tenant, "STUDENT").validUntil();
            identity(platform, 0, "SUPER_ADMIN");
            cooperation.change(tenant, new CooperationService.Change("GENERAL", generalTerms));
            assertEquals(extended, billing.access(student, tenant, "STUDENT").validUntil());
            assertNotEquals(code, cooperation.setting(tenant).inviteCode());
            assertEquals(3, cooperation.setting(tenant).studentMonths());
        } finally {
            TenantContext.clear();
            SecurityContextHolder.clearContext();
        }
    }

    private CooperationRegistration.Application application(String name, String mode, String phone) {
        return new CooperationRegistration.Application(name, phone, "", "", name, "Cooperation-test-2026", mode, "123456");
    }

    private long accountField(String name, boolean tenant) {
        return db.queryForObject("SELECT " + (tenant ? "tenant_id" : "id") + " FROM t_user WHERE user_name=?", Long.class, name);
    }

    private LocalDate rechargeMembershipOf(long student, long tenant) {
        identity(student, tenant, "STUDENT");
        return recharge.mine().membershipUntil();
    }

    @Test
    void enforcesPlatformManagedPermissionAndPreservesRoleScope() throws Exception {
        long tenant = db.queryForObject("SELECT id FROM t_tenant WHERE status=1 AND deleted=0 LIMIT 1", Long.class);
        long admin = createUser(tenant, "ADMIN", 0);
        long student = createUser(tenant, "STUDENT", 0);
        long platform = createUser(0, "SUPER_ADMIN", 0);
        var keys = new java.util.ArrayList<String>();
        String adminSession = testSession(admin, tenant, "ADMIN", keys);
        String studentSession = testSession(student, tenant, "STUDENT", keys);
        String platformSession = testSession(platform, 0, "SUPER_ADMIN", keys);
        String api = "/api/saas/permissions/STUDENT";
        try {
            http.perform(get(api).header("Authorization",adminSession)).andExpect(status().isForbidden());
            http.perform(put(api).header("Authorization",platformSession).contentType("application/json")
                    .content("{\"feature\":\"MISTAKES\",\"read\":false,\"write\":false}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
            http.perform(get("/api/permissions/me").header("Authorization",studentSession))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.hiddenPages[0]").value("/mistake"));
            for (String path : List.of("/api/practice/mistakes", "/api/practice/mistakes/")) {
                http.perform(get(path).header("Authorization",studentSession)).andExpect(status().isForbidden());
            }
            http.perform(get("/api/billing/recharge/mine").header("Authorization",studentSession))
                    .andExpect(status().isOk());
            http.perform(put(api).header("Authorization",platformSession).contentType("application/json")
                    .content("{\"feature\":\"MISTAKES\",\"read\":true,\"write\":false}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
            http.perform(get("/api/practice/mistakes").header("Authorization",studentSession))
                    .andExpect(status().isOk());
            http.perform(get("/api/student/page").header("Authorization",studentSession)).andExpect(status().isForbidden());
            http.perform(put("/api/saas/permissions/ADMIN").header("Authorization",platformSession).contentType("application/json")
                    .content("{\"feature\":\"STUDENTS\",\"read\":true,\"write\":false}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
            http.perform(get("/api/student/page").header("Authorization",adminSession)).andExpect(status().isOk());
            http.perform(post("/api/student").header("Authorization",adminSession).contentType("application/json").content("{}"))
                    .andExpect(status().isForbidden());
            http.perform(get("/api/student/page").header("Authorization",platformSession)).andExpect(status().isOk());
        } finally {
            keys.forEach(authSessions::revoke);
        }
    }

    @Test
    void teacherStatisticsFollowRosterAndCompletedLessons() {
        long tenant = db.queryForObject("SELECT id FROM t_tenant WHERE deleted=0 LIMIT 1", Long.class);
        long admin = createUser(tenant, "ADMIN", 0);
        long teacher = createUser(tenant, "TEACHER", 0);
        long direct = createUser(tenant, "STUDENT", 0);
        long enrolled = createUser(tenant, "STUDENT", 0);
        long outside = createUser(tenant + 1, "STUDENT", 0);
        LocalDate current = YearMonth.now(java.time.ZoneId.of("Asia/Shanghai")).atDay(1);
        try {
            identity(admin, tenant, "ADMIN");
            var dto = new ClassCreateDTO();
            dto.setClassName("教师统计-" + UUID.randomUUID());
            dto.setAssistantTeacherId(String.valueOf(teacher));
            dto.setAssistantTeacherHourlyRate(BigDecimal.ZERO);
            dto.setStudentIds(List.of(String.valueOf(direct), String.valueOf(enrolled)));
            classes.addClassWithDetails(dto);
            long classId = db.queryForObject("SELECT id FROM t_class WHERE class_name=?", Long.class, dto.getClassName());
            for (long student : List.of(direct, outside)) db.update("""
                    INSERT INTO t_teacher_student (teacher_code,student_code,org_code,subject_code,bind_status)
                    VALUES (?,?,?,'GENERAL',1)
                    """, teacher, student, tenant);
            for (int status : List.of(0, 3, 4)) db.update("""
                    INSERT INTO t_course_schedule (teacher_id,tenant_id,class_id,course_name,week_day,start_time,end_time,plan_date,status)
                    VALUES (?,?,?,'统计测试',1,?,'15:00',?,?)
                    """, teacher, tenant, classId, "1" + status + ":00", current, status);
            long schedule = db.queryForObject("SELECT id FROM t_course_schedule WHERE teacher_id=? AND status=4",Long.class,teacher);
            for (long student : List.of(direct, enrolled)) {
                db.update("""
                        INSERT INTO t_class_record (schedule_id,teacher_id,tenant_id,class_id,student_id,course_date,start_time,end_time,status)
                        VALUES (?,?,?,?,?,?,'09:00','10:00',2), (0,?,?,?,?,?,'09:00','10:00',2)
                        """, schedule,teacher,tenant,classId,student,current,
                        teacher,tenant,classId,student,current.minusMonths(1));
            }
            var detail = teachers.getDetail(teacher);
            assertEquals(2, detail.getStudentCount());
            assertEquals(2L, detail.getTotalLessons());
            assertEquals(1L, detail.getMonthlyLessons());
            db.update("UPDATE t_class_user SET status=0 WHERE class_id=? AND user_id=?", classId,enrolled);
            db.update("UPDATE t_course_schedule SET status=4 WHERE teacher_id=? AND status=0",teacher);
            var query = new com.ai.learning.modules.teacher.dto.TeacherQueryDTO();
            query.setTeacherId(teacher);
            var row = teachers.pageQuery(query).getRecords().get(0);
            assertEquals(1, row.getStudentCount());
            assertEquals(3L, row.getTotalLessons());
            assertEquals(2L, row.getMonthlyLessons());
        } finally {
            TenantContext.clear();
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void studentLeaveFollowsRescheduledLessonAndSurvivesCompletion() {
        long tenant = db.queryForObject("SELECT id FROM t_tenant WHERE deleted=0 LIMIT 1", Long.class);
        long admin = createUser(tenant, "ADMIN", 0);
        long teacher = createUser(tenant, "TEACHER", 0);
        long student = createUser(tenant, "STUDENT", 0);
        long unrelated = createUser(tenant, "STUDENT", 0);
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        LocalDate tomorrow = today.plusDays(1);
        try {
            identity(admin, tenant, "ADMIN");
            courses.add(schedule(tomorrow, teacher, student, "09:00", "10:00"));
            Long id = db.queryForObject("SELECT id FROM t_course_schedule WHERE teacher_id=? AND student_id=?",
                    Long.class, teacher, student);

            identity(unrelated, tenant, "STUDENT");
            assertThrows(BusinessException.class, () -> courses.requestStudentLeave(id, "未报名"));
            identity(student, tenant, "STUDENT");
            assertTrue(history.mine(tomorrow, tomorrow, false).get(0).canRequestLeave());
            courses.requestStudentLeave(id, "就医");
            courses.requestStudentLeave(id, "重复请求");
            assertTrue(history.mine(tomorrow, tomorrow, false).get(0).onLeave());

            identity(admin, tenant, "ADMIN");
            assertEquals("就医", db.queryForObject("SELECT operate_reason FROM t_course_schedule WHERE id=?",String.class,id));
            var move = new CourseScheduleDTO();
            move.setId(id);
            move.setOperateType("RESCHEDULE");
            move.setOperateReason("调整时间");
            move.setPlanDate(today);
            courses.update(move);
            assertTrue(courses.planStudents(id).get(0).onLeave());

            identity(student, tenant, "STUDENT");
            assertTrue(history.mine(tomorrow, tomorrow, false).isEmpty());
            assertTrue(history.mine(today, today, false).get(0).onLeave());

            identity(teacher, tenant, "TEACHER");
            assertEquals(1, history.mine(today, today, false).get(0).leaveCount());
            var action = new CourseScheduleDTO();
            action.setId(id);
            action.setOperateType("START");
            courses.update(action);
            action.setOperateType("COMPLETE");
            courses.update(action);

            identity(student, tenant, "STUDENT");
            var completed = history.mine(today, today, true).get(0);
            assertEquals(4, completed.status());
            assertTrue(completed.onLeave());
            assertFalse(completed.canRequestLeave());
            assertThrows(BusinessException.class, () -> courses.requestStudentLeave(id, "已经结束"));
            identity(admin, tenant, "ADMIN");
            assertEquals(4, history.institution(today, today).get(0).status());
            assertEquals(4, db.queryForObject("SELECT status FROM t_class_record WHERE schedule_id=? AND student_id=?",
                    Integer.class, id, student));
        } finally {
            TenantContext.clear();
            SecurityContextHolder.clearContext();
        }
    }

    private void completedWrongQuestion(long tenant, long student, long practice, long question) {
        db.update("""
                INSERT INTO t_practice(id,student_code,title,subject,status,tenant_id,finish_time,graded_before)
                VALUES (?,?,'QA answer','JHighSchool_Math',2,?,NOW(),1)
                """, practice, Long.toString(student), tenant);
        db.update("""
                INSERT INTO t_question(id,exam_activity_id,question_no,content,answer,type,deleted)
                VALUES (?,?,2,'Old question','C',5,0)
                """, question, practice);
        db.update("""
                INSERT INTO t_student_answer(id,exam_activity_id,student_code,question_id,student_answer,is_correct,grade_status)
                VALUES (?,?,?,?, 'B',false,'wrong')
                """, question, practice, Long.toString(student), question);
    }

    @Test
    void manualCorrectionsRequireGrantAndPreserveTenantScope() throws Exception {
        long root = createUser(0, "SUPER_ADMIN", 0);
        long admin = createUser(1, "ADMIN", 0);
        long other = createUser(2, "ADMIN", 0);
        long student = createUser(1, "STUDENT", 0);
        completedWrongQuestion(1, student, 880401L, 880402L);
        List<String> keys = new java.util.ArrayList<>();
        String rootSession = testSession(root, 0, "SUPER_ADMIN", keys);
        String adminSession = testSession(admin, 1, "ADMIN", keys);
        String otherSession = testSession(other, 2, "ADMIN", keys);
        String studentSession = testSession(student, 1, "STUDENT", keys);
        String path = "/api/practice/880401/manual-grading/880402";
        String edit = """
                {"studentAnswer":"4","verdict":"correct","note":"QA validation","complexity":2,
                 "feedback":"Checked","webReview":{"questionNo":2,"stem":"Compute 2 squared.","type":"填空题",
                 "standardAnswer":"4","options":[],"solutionSteps":["2 × 2"],"knowledgePoints":["Squares"]}}
                """;
        try {
            http.perform(post(path).header("Authorization",adminSession).contentType("application/json").content(edit))
                    .andExpect(status().isForbidden());
            http.perform(post(path).header("Authorization",studentSession).contentType("application/json").content(edit))
                    .andExpect(status().isForbidden());
            http.perform(put("/api/saas/permissions/ADMIN").header("Authorization",rootSession).contentType("application/json")
                    .content("{\"feature\":\"MANUAL_GRADING\",\"read\":true,\"write\":true}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
            http.perform(post(path).header("Authorization",otherSession).contentType("application/json").content(edit))
                    .andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.not(200)));
            http.perform(post(path).header("Authorization",adminSession).contentType("application/json").content(edit))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
            assertEquals("Compute 2 squared.", db.queryForObject("SELECT content FROM t_question WHERE id=880402", String.class));
            assertEquals(1, db.queryForObject("SELECT correct_count FROM t_practice WHERE id=880401", Integer.class));
            assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM t_practice_manual_grade WHERE question_id=880402", Integer.class));
        } finally {
            keys.forEach(authSessions::revoke);
        }
    }

    private void authenticateTestUser(String token, long user) {
        authSessions.create(token, user, db.queryForObject("SELECT password FROM t_user WHERE id=?", String.class, user));
    }

    private String testSession(long user, long tenant, String role, List<String> keys) {
        String token = jwt.createToken(user, tenant, role);
        authenticateTestUser(token, user);
        keys.add(token);
        return "Bearer " + token;
    }

    private void temporary(String file) throws Exception {
        for (String statement : Files.readString(Path.of(file)).split(";")) {
            if (!statement.isBlank()) db.execute(statement.replaceFirst("CREATE TABLE", "CREATE TEMPORARY TABLE"));
        }
    }
    private void identity(long id, long tenant, String role) {
        TenantContext.setTenantId(tenant);
        TenantContext.setTenantName(role);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(id, null, List.of()));
    }
    private long createUser(long tenant, String role, int daysAgo) {
        String name = UUID.randomUUID().toString();
        db.update("INSERT INTO t_user (tenant_id, role, user_name, password, status, create_time) VALUES (?, ?, ?, ?, 1, ?)",
                tenant, role, name, "test-only", LocalDateTime.now().minusDays(daysAgo));
        return db.queryForObject("SELECT id FROM t_user WHERE user_name=?", Long.class, name);
    }
    private CourseScheduleDTO schedule(LocalDate date, long teacher, Long student, String start, String end) {
        var dto = new CourseScheduleDTO();
        dto.setTeacherId(teacher);
        dto.setStudentId(student);
        dto.setCourseName("测试课程");
        dto.setPlanDate(date);
        dto.setWeekDay(date.getDayOfWeek().getValue());
        dto.setStartTime(start);
        dto.setEndTime(end);
        dto.setHourlyRate(new BigDecimal("120.50"));
        return dto;
    }
}
