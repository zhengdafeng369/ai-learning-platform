package com.ai.learning.modules.practice;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class SubjectAvailability {
    private final JdbcTemplate db;

    public List<String> enabled() {
        return db.queryForList("SELECT subject FROM t_practice_subject_open ORDER BY subject", String.class);
    }

    public void requireOpen(String subject) {
        String code = SubjectRules.schoolSubject(subject);
        if (db.queryForObject("SELECT COUNT(*) FROM t_practice_subject_open WHERE subject=?", Integer.class, code) == 0)
            throw new BusinessException("该学段的科目尚未开放，请联系超级管理员");
    }

    @Transactional
    public void setOpen(String subject, boolean open) {
        String code = SubjectRules.schoolSubject(subject);
        if (!code.equals(subject)) throw new BusinessException("请选择明确学段的科目");
        if (open) db.update("INSERT IGNORE INTO t_practice_subject_open(subject) VALUES (?)", code);
        else db.update("DELETE FROM t_practice_subject_open WHERE subject=?", code);
    }
}
