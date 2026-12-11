-- ============================================================
-- 试卷批改系统 - 表结构补充脚本
-- 适用数据库：ai_learning
-- 执行时间：部署前一次性执行
-- ============================================================

USE ai_learning;

-- ============================================================
-- 一、t_practice 补充统计字段
-- 用途：批改完成后记录学生得分、正确题数、错误题数
-- ============================================================

ALTER TABLE t_practice
  ADD COLUMN student_score  DECIMAL(5,2) DEFAULT NULL COMMENT '学生得分' AFTER total_score,
  ADD COLUMN correct_count  INT DEFAULT NULL COMMENT '正确题数' AFTER student_score,
  ADD COLUMN wrong_count    INT DEFAULT NULL COMMENT '错误题数' AFTER correct_count;


-- ============================================================
-- 二、t_student_answer 补充批改详情字段
-- 用途：存储 DeepSeek 返回的知识点、解题步骤、其他解法、学习建议
-- 原因：原 error_reason 仅 200 字符，无法容纳完整批改信息
-- ============================================================

ALTER TABLE t_student_answer
  ADD COLUMN knowledge_points       TEXT DEFAULT NULL COMMENT '涉及知识点(JSON数组)' AFTER error_type,
  ADD COLUMN solution_steps         TEXT DEFAULT NULL COMMENT '标准解题步骤(JSON数组)' AFTER knowledge_points,
  ADD COLUMN alternative_solutions  TEXT DEFAULT NULL COMMENT '其他解法(JSON数组)' AFTER solution_steps,
  ADD COLUMN feedback               TEXT DEFAULT NULL COMMENT '个性化学习建议' AFTER alternative_solutions;


-- ============================================================
-- 三、索引优化（可选，数据量大时建议添加）
-- ============================================================

-- t_practice：定时任务按 status + create_time 扫描
ALTER TABLE t_practice
  ADD INDEX idx_status_create (status, create_time);

-- t_student_answer：按题目查询批改结果
ALTER TABLE t_student_answer
  ADD INDEX idx_question (question_id);

-- t_knowledge_point：按名称查找知识点（避免重复创建）
ALTER TABLE t_knowledge_point
  ADD INDEX idx_name (name);


-- ============================================================
-- 五、题目级复用题库（同一道题只让 AI 生成一次标准答案）
-- 用途：/api/ocr/recognize 命中后客观题本地比对、主观题轻量 AI 裁判
-- 说明：应用启动后首次使用会自动建表（CREATE TABLE IF NOT EXISTS），
--       此段 SQL 供手工初始化或审计用
-- ============================================================

CREATE TABLE IF NOT EXISTS t_question_bank (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    content_hash CHAR(40) NOT NULL COMMENT '带版本的题目指纹',
    subject VARCHAR(50) DEFAULT NULL COMMENT '学科编码',
    question_type VARCHAR(20) DEFAULT NULL COMMENT '题型',
    content TEXT COMMENT '题干（便于人工核对）',
    standard_answer TEXT COMMENT '标准答案',
    knowledge_points LONGTEXT COMMENT '知识点 JSON',
    hit_count INT NOT NULL DEFAULT 0 COMMENT '命中次数',
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_qbank_hash (content_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='题目标准答案复用库';


-- ============================================================
-- 四、验证（执行后查看结果）
-- ============================================================

SELECT '=== t_practice 字段 ===' AS info;
SHOW COLUMNS FROM t_practice;

SELECT '=== t_student_answer 字段 ===' AS info;
SHOW COLUMNS FROM t_student_answer;