package com.ai.learning.modules.practice;

import com.ai.learning.framework.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 练习开放学科的白名单（表 t_practice_subject_open），决定「哪些学段+学科可以上传批改」。
 *
 * <p>学科代码统一先经 {@link SubjectRules#schoolSubject(String)} 归一化，因此库里存的是带学段的编码
 * （如 JHighSchool_Math）。未在白名单内的学科，上传与拍照识题都会被拒绝，避免把模型能力用在不支持的口径上。
 * 该表是全局配置，不含租户维度，修改只允许超级管理员操作。</p>
 */
@Service
@RequiredArgsConstructor
public class SubjectAvailability {
    private final JdbcTemplate db;

    /**
     * 当前已开放的学科编码列表（按编码排序），供前端渲染可选项。
     */
    public List<String> enabled() {
        return db.queryForList("SELECT subject FROM t_practice_subject_open ORDER BY subject", String.class);
    }

    /**
     * 断言该学科已开放，未开放时抛业务异常。
     *
     * @param subject 可传中文名、带学段编码或简称，方法内部会归一化
     * @throws BusinessException 归一化失败或不在白名单内
     */
    public void requireOpen(String subject) {
        String code = SubjectRules.schoolSubject(subject);
        if (db.queryForObject("SELECT COUNT(*) FROM t_practice_subject_open WHERE subject=?", Integer.class, code) == 0)
            throw new BusinessException("该学段的科目尚未开放，请联系超级管理员");
    }

    /**
     * 开启或关闭某学科的练习（幂等：重复开启/关闭不会报错）。
     *
     * <p>入参必须是明确学段的编码（例如 JHighSchool_Math），只给中文名或不带学段的简称会被拒绝，
     * 因为白名单是按学段区分的。</p>
     */
    @Transactional
    public void setOpen(String subject, boolean open) {
        String code = SubjectRules.schoolSubject(subject);
        if (!code.equals(subject)) throw new BusinessException("请选择明确学段的科目");
        if (open) db.update("INSERT IGNORE INTO t_practice_subject_open(subject) VALUES (?)", code);
        else db.update("DELETE FROM t_practice_subject_open WHERE subject=?", code);
    }
}
