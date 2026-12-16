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

/**
 * 独立教师（个人教师，非机构账号）的邀请码与学生名册管理。
 *
 * <p>独立教师通过 24 位十六进制邀请码让学生加入自己的名册；加入后只建立
 * 「邀请名册」关系，不改变学生原有机构归属，也不影响历史学习记录的可见性。</p>
 *
 * <p>所有方法都要求当前账号是独立教师或独立学生（{@code user_type} 为
 * INDEPENDENT_TEACHER / INDEPENDENT_STUDENT），否则抛业务异常。
 * 加入关系时会对邀请码行加 {@code FOR UPDATE} 锁，避免邀请码被并发更换造成错绑。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class IndependentTeacherInvites {
    private final JdbcTemplate db;
    private final BillingService billing;

    /** 名册成员条目，仅含主键与姓名。 */
    public record Member(String id, String name) {}

    /**
     * 独立教师视角的概览：当前邀请码与已加入的学生名册。
     *
     * @param code 邀请码，未生成时为 null
     */
    public record Overview(String code, List<Member> members) {}

    /** 读取当前独立教师的邀请码与名册，名册按加入时间倒序。 */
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

    /**
     * 重新生成邀请码，旧码立即失效。
     *
     * <p>按教师唯一定位做 upsert，因此每名独立教师只有一个有效邀请码。</p>
     *
     * @return 新生成的 24 位邀请码
     */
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

    /**
     * 学生用邀请码预览即将加入的教师信息，只读不加锁。
     *
     * @throws com.ai.learning.framework.exception.BusinessException 邀请码格式错误、无效或已失效
     */
    public Member preview(String code) {
        requireIndependent("STUDENT");
        return teacher(code, false);
    }

    /** This relationship is an invitation roster. Institution and historical learning access stay separate. */
    /**
     * 学生凭邀请码加入教师名册，重复加入幂等。
     *
     * @param expectedTeacher 学生在预览页看到的教师 ID，用于防止邀请码在提交前被更换
     * @throws com.ai.learning.framework.exception.BusinessException 邀请码失效或教师已变更
     */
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

    /** 当前独立学生已加入的教师名册，按加入时间倒序。 */
    public List<Member> teachers() {
        long student = requireIndependent("STUDENT");
        return db.query("""
                SELECT t.id,t.user_name FROM t_independent_teacher_student r JOIN t_user t ON t.id=r.teacher_id
                WHERE r.student_id=? AND t.role='TEACHER' AND t.user_type='INDEPENDENT_TEACHER'
                  AND t.status=1 AND t.deleted=0 ORDER BY r.joined_at DESC,t.id
                """, (rs, n) -> new Member(rs.getString(1), rs.getString(2)), student);
    }

    /** 独立教师把指定学生移出名册，仅能操作自己名册内的学生。 */
    public void removeStudent(long studentId) {
        removeRelationship(requireIndependent("TEACHER"), studentId);
    }

    /** 独立学生主动退出某教师名册。 */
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
