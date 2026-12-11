-- ============================================================
-- 模型 token 消耗明细表
-- 适用数据库：ai_learning
-- 执行时间：部署前一次性执行（由 Java 端负责 DDL，本脚本供其参考执行）
-- 用途：按"试卷 × 环节 × 模型"记录每次大模型调用的 token 消耗，
--       支持成本核算、环节成本分析、按学科/时间聚合等。
-- ============================================================

USE ai_learning;

CREATE TABLE IF NOT EXISTS t_token_usage (
    id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    practice_id       BIGINT       NOT NULL COMMENT '关联 t_practice.id',
    stage             VARCHAR(32)  NOT NULL COMMENT '环节: correction(批改)/judge(AI裁判)/answer_match(答题卡兜底)/vision_figure(图形描述)/vision_handwriting(手写提取)/vision_e2e(端到端)',
    model             VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '模型名(如 deepseek-chat / deepseek-flash / qwen-vl-max)',
    prompt_tokens     INT          NOT NULL DEFAULT 0 COMMENT '输入 token（视觉为 input_tokens）',
    completion_tokens INT          NOT NULL DEFAULT 0 COMMENT '输出 token',
    total_tokens      INT          NOT NULL DEFAULT 0 COMMENT '总 token',
    create_time       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '调用时间',
    PRIMARY KEY (id),
    KEY idx_practice (practice_id),
    KEY idx_stage (stage),
    KEY idx_create_time (create_time)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '模型token消耗明细表（每次大模型调用一行）';
