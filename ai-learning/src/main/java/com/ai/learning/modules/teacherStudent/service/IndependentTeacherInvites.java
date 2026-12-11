package com.ai.learning.modules.teacherStudent.service;

import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.modules.billing.BillingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class IndependentTeacherInvites {
    private final JdbcTemplate db;
    private final BillingService billing;

    public record Member(String id, String name) {}
    public record Overview(String code, List<Member> members) {}

    public Overview overview() {
        long teacher = requireIndependent("TEACHER");
        String code = db.query("SELECT invite_code FROM t_independent_teacher_invite WHERE teacher_id=?",
                rs -> rs.next() ? rs.getString(1) : null, teacher);
        return new Overview(code, db.query("""
                SELECT u.id,u.user_name FROM t_independent_teacher_student r JOIN t_user u ON u.id=r.student_id
                WHERE r.teacher_id=? AND u.role='STUDENT' AND u.user_type='INDEPENDENT_STUDENT'
                  AND u.deleted=0 AND u.status=1 ORDER BY r.joined_at DESC,u.id
                """, (rs, n) -> new Member(rs.getString(1), rs.getString(2)), teacher));
    }

    public String renewCode() {
        long teacher = requireIndependent("TEACHER");
        String code = UUID.randomUUID().toString().replace("-", "").substring(0, 24).toUpperCase(java.util.Locale.ROOT);
        db.update("""
                INSERT INTO t_independent_teacher_invite (teacher_id,invite_code) VALUES (?,?)
                ON DUPLICATE KEY UPDATE invite_code=VALUES(invite_code)
                """, teacher, code);
        log.info("独立教师邀请码已更新，teacherId={}", teacher);
        return code;
    }

    public Member preview(String code) {
        requireIndependent("STUDENT");
        return teacher(code, false);
    }

    /** This relationship is an invitation roster. Institution and historical learning access stay separate. */
    @Transactional
    public void join(String code, String expectedTeacher) {
        long student = requireIndependent("STUDENT");
        Member teacher = teacher(code, true);
        if (!teacher.id().equals(expectedTeacher)) throw new BusinessException("教师邀请码已变更，请重新核对");
        db.update("""
                INSERT INTO t_independent_teacher_student (teacher_id,student_id) VALUES (?,?)
                ON DUPLICATE KEY UPDATE student_id=VALUES(student_id)
                """, Long.parseLong(teacher.id()), student);
        log.info("独立学生加入教师名册，teacherId={},studentId={}", teacher.id(), student);
    }

    public List<Member> teachers() {
        long student = requireIndependent("STUDENT");
        return db.query("""
                SELECT t.id,t.user_name FROM t_independent_teacher_student r JOIN t_user t ON t.id=r.teacher_id
                WHERE r.student_id=? AND t.role='TEACHER' AND t.user_type='INDEPENDENT_TEACHER'
                  AND t.status=1 AND t.deleted=0 ORDER BY r.joined_at DESC,t.id
                """, (rs, n) -> new Member(rs.getString(1), rs.getString(2)), student);
    }

    public void removeStudent(long studentId) {
        removeRelationship(requireIndependent("TEACHER"), studentId);
    }

    public void leaveTeacher(long teacherId) {
        removeRelationship(teacherId, requireIndependent("STUDENT"));
    }

    private void removeRelationship(long teacher, long student) {
        if (db.update("DELETE FROM t_independent_teacher_student WHERE teacher_id=? AND student_id=?",
                teacher, student) > 0) {
            log.info("独立师生关系已解除，teacherId={},studentId={}", teacher, student);
        }
    }

    private Member teacher(String rawCode, boolean lock) {
        String code = rawCode == null ? "" : rawCode.strip().toUpperCase(java.util.Locale.ROOT);
        if (!code.matches("[A-F0-9]{24}")) throw new BusinessException("请输入有效的独立教师邀请码");
        return db.query("""
                SELECT u.id,u.user_name FROM t_independent_teacher_invite i JOIN t_user u ON u.id=i.teacher_id
                WHERE i.invite_code=? AND u.role='TEACHER' AND u.user_type='INDEPENDENT_TEACHER' AND u.status=1 AND u.deleted=0
                """ + (lock ? " FOR UPDATE" : ""), (rs, n) -> new Member(rs.getString(1), rs.getString(2)), code)
                .stream().findFirst().orElseThrow(() -> new BusinessException("邀请码无效或已失效"));
    }

    private long requireIndependent(String role) {
        long id = billing.currentUser();
        if (!Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM t_user WHERE id=? AND role=? AND user_type=? AND deleted=0 AND status=1)
                """, Boolean.class, id, role, "INDEPENDENT_" + role))) {
            throw new BusinessException("此功能仅供独立学生和独立教师使用");
        }
        return id;
    }
}
