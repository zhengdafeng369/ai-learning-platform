-- ============================================================
-- 试卷批改系统 - 失败恢复与数据完整性补充脚本
-- 适用数据库：ai_learning
-- 执行时间：部署前一次性执行
-- ============================================================

USE ai_learning;

-- ============================================================
-- 一、t_practice 增加失败页记录字段
-- 用途：部分切片失败时记录失败页序号（如 "1,3"），
--       让「完成(status=2)」与「完整(failed_pages 为空)」解耦
-- ============================================================

ALTER TABLE t_practice
  ADD COLUMN failed_pages VARCHAR(255) DEFAULT NULL COMMENT '失败页序号(逗号分隔,如1,3)，NULL表示无失败页' AFTER blank_count;


-- ============================================================
-- 二、t_question 增加解题步骤字段
-- 用途：保存 DeepSeek 返回的解题步骤(JSON数组字符串)
-- 原因：原 answer 列语义为「最终答案」，用于客观题本地比对；
--       解题步骤需单独存储，避免列表直接绑 answer 导致 1241 错误
-- ============================================================

ALTER TABLE t_question
  ADD COLUMN solution_steps TEXT DEFAULT NULL COMMENT '解题步骤(JSON数组字符串)' AFTER answer;


-- ============================================================
-- 三、验证（执行后查看结果）
-- ============================================================

SELECT '=== t_practice.failed_pages ===' AS info;
SHOW COLUMNS FROM t_practice LIKE 'failed_pages';

SELECT '=== t_question.solution_steps ===' AS info;
SHOW COLUMNS FROM t_question LIKE 'solution_steps';
