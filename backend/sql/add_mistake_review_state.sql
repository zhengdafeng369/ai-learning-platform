-- 错题集复习状态机：错题状态表 + 复习事件流水。
-- 迁移前置：目标库已应用练习、批改与知识点相关迁移，且 t_student_answer 含 student_code、is_correct、update_time 列。
-- 本迁移只新增表，不改历史数据；历史错题在首次进入错题集时按 pending 登记。

CREATE TABLE IF NOT EXISTS t_mistake_item (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '错题记录ID',
    tenant_id BIGINT DEFAULT NULL COMMENT '租户ID',
    student_id BIGINT NOT NULL COMMENT '学生ID',
    question_id BIGINT NOT NULL COMMENT '题目ID',
    practice_id BIGINT DEFAULT NULL COMMENT '首次答错所在练习ID',
    subject VARCHAR(50) DEFAULT NULL COMMENT '学科编码，同试卷学科',
    knowledge_point_id BIGINT DEFAULT NULL COMMENT '知识点ID，为空时只做题目级判定',
    knowledge_point_name VARCHAR(100) DEFAULT NULL COMMENT '知识点名称快照',
    first_wrong_time DATETIME NOT NULL COMMENT '首次答错时间，判定与排期的锚点',
    state VARCHAR(20) NOT NULL DEFAULT 'pending' COMMENT '复习状态：pending-待巩固，reviewing-复习中，fixed-已修正，dormant-休眠',
    fixed_at DATETIME DEFAULT NULL COMMENT '最近一次转为已修正的时间',
    dormant_at DATETIME DEFAULT NULL COMMENT '最近一次进入休眠的时间',
    last_review_at DATETIME DEFAULT NULL COMMENT '最近一次提交复习结果的时间',
    relapse_count INT NOT NULL DEFAULT 0 COMMENT '答错复发次数',
    created_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_mistake_student_question (student_id, question_id),
    KEY idx_mistake_student_state (student_id, state),
    KEY idx_mistake_tenant_state (tenant_id, state)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='错题集复习状态表，一条错题一条记录';

CREATE TABLE IF NOT EXISTS t_mistake_review_log (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '复习事件ID',
    mistake_id BIGINT NOT NULL COMMENT '错题记录ID，指向 t_mistake_item',
    student_id BIGINT NOT NULL COMMENT '学生ID',
    tenant_id BIGINT DEFAULT NULL COMMENT '租户ID',
    stage VARCHAR(20) NOT NULL COMMENT '复习阶段：w1_morning-w1_noon-w1_evening-w2-w3-w4-monthly',
    action VARCHAR(20) NOT NULL COMMENT '复习动作：self_test-原题自测，variant-同类题，acceptance-W4验收，monthly_recap-月末回归',
    result VARCHAR(20) NOT NULL COMMENT '复习结果：smooth-顺畅，stuck-卡住，wrong-答错',
    corrected TINYINT(1) NOT NULL DEFAULT 0 COMMENT '本次是否答对：0-否，1-是',
    answered_at DATETIME NOT NULL COMMENT '本次复习提交时间',
    created_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_mistake_log_mistake_time (mistake_id, answered_at),
    KEY idx_mistake_log_student_time (student_id, answered_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='错题复习事件流水，月末回归与复发统计依赖此表';
