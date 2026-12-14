-- =============================================================================
-- 家长报告「基线对比」演示造数：为演示班补 2 名有真实作答数据的学生
--
-- 用途
--   演示班 t_class.id = 88（tenant 19，「演示班·五年级数学」）原本只有 1 名学生
--   「刘诗晗」(2067904837332308468)。WeeklyStudyReport 的班均要求至少 3 人参与，
--   本脚本新建 2 名学生、各复制 3 份刘诗晗当期的练习（含题目与逐题作答），
--   使 /api/public/report/code/246810 的 baseline.classRate / classSize 有值。
--
-- 口径依据（backend/src/main/java/com/ai/learning/modules/practice/service/）
--   WeeklyStudyReport.classTotals() 先按 t_class_user(role_type='STUDENT',status=1)
--   取班级成员，再按
--       p.tenant_id = 租户 AND (p.student_code = CAST(uid AS CHAR)
--           OR (p.user_id = uid AND EXISTS(t_user owner WHERE owner.id=p.user_id
--                                          AND owner.user_no = p.student_code)))
--       AND p.deleted = 0 AND p.finish_time IS NOT NULL
--       AND COALESCE(p.exam_time, p.finish_time) 落在统计周期内
--   关联 t_student_answer(a.exam_activity_id = p.id AND a.student_code = p.student_code)
--   与 t_question(q.id = a.question_id AND q.exam_activity_id = p.id AND q.deleted = 0)。
--   因此复制练习时 student_code / user_id / user_no 必须同时指向新学生，
--   作答行的 student_code 必须等于练习的 student_code。
--
-- 幂等
--   所有写入都带 NOT EXISTS / LEFT JOIN ... IS NULL 守卫，重复执行只补缺失行。
--   新建行的主键使用固定 ID 命名空间，便于查重与回滚：
--     学生账号   2067904837332308473 / 2067904837332308474
--     练习       2130900000000000101 ~ 2130900000000000106
--     题目       2130900000000000000 + seq*1000 + 题序
--     作答       2130900000000100000 + seq*2000 + 题序
--
-- 只读保护
--   不修改 t_practice / t_student_answer 中 student_code = 2067904837332308468 的行，
--   不改动班级 88 既有的成员关系（id=223），只更新 t_class.current_student_count。
--   不触碰计费/用量表（t_practice_grading_source / t_practice_grading_usage 等）。
--
-- 执行
--   /usr/local/opt/mysql@8.0/bin/mysql -h127.0.0.1 -uroot -proot ai_learning \
--     < backend/scripts/demo-class-seed.sql
--   回滚语句见文件末尾，仅作注释，不执行。
-- =============================================================================

SET @src = 2067904837332308468;              -- 刘诗晗（源数据，只读）
SET @wang = 2067904837332308473;             -- 王小明（新建）
SET @li = 2067904837332308474;               -- 李思远（新建）
SET @tenant = 19;
SET @class = 88;

-- ---------------------------------------------------------------------------
-- 1. 学生账号（复制源学生的密码散列，其余字段按演示学生填写）
-- ---------------------------------------------------------------------------
INSERT INTO t_user (id, user_no, user_name, password, grade, gender, status, user_type,
                    tenant_id, role, deleted, registration_source, create_time, update_time)
SELECT @wang, CAST(@wang AS CHAR), '王小明', s.password, s.grade, 1, 1, 'INSTITUTION',
       @tenant, 'STUDENT', 0, s.registration_source, NOW(), NOW()
FROM t_user s
WHERE s.id = @src
  AND NOT EXISTS (SELECT 1 FROM t_user x WHERE x.id = @wang);

INSERT INTO t_user (id, user_no, user_name, password, grade, gender, status, user_type,
                    tenant_id, role, deleted, registration_source, create_time, update_time)
SELECT @li, CAST(@li AS CHAR), '李思远', s.password, s.grade, 1, 1, 'INSTITUTION',
       @tenant, 'STUDENT', 0, s.registration_source, NOW(), NOW()
FROM t_user s
WHERE s.id = @src
  AND NOT EXISTS (SELECT 1 FROM t_user x WHERE x.id = @li);

-- 学生扩展信息
INSERT INTO t_student_info (user_id, grade, address, join_time, tenant_id, deleted, create_time, update_time)
SELECT u.id, s.grade, s.address, NOW(), @tenant, 0, NOW(), NOW()
FROM t_user u
JOIN t_student_info s ON s.user_id = @src
WHERE u.id IN (@wang, @li)
  AND NOT EXISTS (SELECT 1 FROM t_student_info x WHERE x.user_id = u.id);

-- 加入班级 88
INSERT INTO t_class_user (class_id, user_id, user_type, role_type, status, join_time,
                          tenant_id, create_time, update_time)
SELECT @class, u.id, 'STUDENT', 'STUDENT', 1, NOW(), @tenant, NOW(), NOW()
FROM t_user u
WHERE u.id IN (@wang, @li)
  AND NOT EXISTS (SELECT 1 FROM t_class_user m WHERE m.class_id = @class AND m.user_id = u.id);

-- ---------------------------------------------------------------------------
-- 2. 复制映射：每名学生 3 份当期（2026-12）有批改结果的练习
--    王小明：数学月考（三）/ 语文周测（第 8 周）/ 数学周测（第 7 周）
--    李思远：化学小练（四）/ 英语周测（第 8 周）/ 数学周测（第 7 周）
-- ---------------------------------------------------------------------------
DROP TEMPORARY TABLE IF EXISTS tmp_seed_practice;
CREATE TEMPORARY TABLE tmp_seed_practice (
    seq          INT         NOT NULL PRIMARY KEY,
    src_id       BIGINT      NOT NULL,
    src_code     VARCHAR(32) NOT NULL,
    new_pid      BIGINT      NOT NULL,
    student_id   BIGINT      NOT NULL,
    student_code VARCHAR(32) NOT NULL,
    UNIQUE KEY uk_new_pid (new_pid)
);

INSERT INTO tmp_seed_practice (seq, src_id, src_code, new_pid, student_id, student_code) VALUES
    (1, 2129900000000000027, CAST(@src AS CHAR), 2130900000000000101, @wang, CAST(@wang AS CHAR)),
    (2, 2129900000000000026, CAST(@src AS CHAR), 2130900000000000102, @wang, CAST(@wang AS CHAR)),
    (3, 2129900000000000023, CAST(@src AS CHAR), 2130900000000000103, @wang, CAST(@wang AS CHAR)),
    (4, 2129900000000000025, CAST(@src AS CHAR), 2130900000000000104, @li,   CAST(@li   AS CHAR)),
    (5, 2129900000000000024, CAST(@src AS CHAR), 2130900000000000105, @li,   CAST(@li   AS CHAR)),
    (6, 2129900000000000023, CAST(@src AS CHAR), 2130900000000000106, @li,   CAST(@li   AS CHAR));

-- ---------------------------------------------------------------------------
-- 3. 练习主表（归属字段 student_code / user_id 同时指向新学生）
-- ---------------------------------------------------------------------------
INSERT INTO t_practice (id, student_code, title, subject, total_score, student_score,
                        correct_count, wrong_count, status, result, error_msg, retry_count,
                        create_time, update_time, user_id, finish_time, tenant_id, deleted,
                        blank_count, failed_pages, processed_pages, total_pages, graded_before,
                        rerun_question_id, grading_claim, grading_heartbeat_at, exam_time,
                        detected_paper_name)
SELECT t.new_pid, t.student_code, p.title, p.subject, p.total_score, p.student_score,
       p.correct_count, p.wrong_count, p.status, p.result, p.error_msg, p.retry_count,
       p.create_time, p.update_time, t.student_id, p.finish_time, p.tenant_id, p.deleted,
       p.blank_count, p.failed_pages, p.processed_pages, p.total_pages, p.graded_before,
       p.rerun_question_id, NULL, NULL, p.exam_time,
       p.detected_paper_name
FROM t_practice p
JOIN tmp_seed_practice t ON t.src_id = p.id AND p.student_code = t.src_code
LEFT JOIN t_practice x ON x.id = t.new_pid
WHERE x.id IS NULL;

-- ---------------------------------------------------------------------------
-- 4. 题目（题目 ID 与源题一一映射，答案/解析/知识点/切图路径原样复制）
-- ---------------------------------------------------------------------------
DROP TEMPORARY TABLE IF EXISTS tmp_seed_question;
CREATE TEMPORARY TABLE tmp_seed_question (
    seq     INT    NOT NULL,
    src_qid BIGINT NOT NULL,
    new_qid BIGINT NOT NULL,
    PRIMARY KEY (seq, src_qid),
    UNIQUE KEY uk_new_qid (new_qid)
);

INSERT INTO tmp_seed_question (seq, src_qid, new_qid)
SELECT t.seq, q.id,
       2130900000000000000 + t.seq * 1000
           + CAST(ROW_NUMBER() OVER (PARTITION BY t.seq ORDER BY q.id) AS SIGNED)
FROM t_question q
JOIN tmp_seed_practice t ON t.src_id = q.exam_activity_id
WHERE q.deleted = 0;

INSERT INTO t_question (id, exam_activity_id, question_no, content, answer, solution_steps,
                        score, type, image_url, knowledge_point_id, difficulty, deleted,
                        create_time, update_time, global_id, page_no, crop_path, figure_paths,
                        cognitive_complexity)
SELECT mq.new_qid, t.new_pid, q.question_no, q.content, q.answer, q.solution_steps,
       q.score, q.type, q.image_url, q.knowledge_point_id, q.difficulty, q.deleted,
       q.create_time, q.update_time, q.global_id, q.page_no, q.crop_path, q.figure_paths,
       q.cognitive_complexity
FROM tmp_seed_question mq
JOIN tmp_seed_practice t ON t.seq = mq.seq
JOIN t_question q ON q.id = mq.src_qid
LEFT JOIN t_question x ON x.id = mq.new_qid
WHERE x.id IS NULL;

-- ---------------------------------------------------------------------------
-- 5. 逐题作答（grade_status / is_correct / error_reason 保持源行状态，
--    保证 graded / blank / 错因统计口径与刘诗晗一致）
-- ---------------------------------------------------------------------------
INSERT INTO t_student_answer (id, exam_activity_id, student_code, question_id, student_answer,
                              is_correct, obtain_score, error_reason, error_type, knowledge_points,
                              solution_steps, alternative_solutions, feedback, create_time,
                              update_time, grade_status)
SELECT z.new_aid, z.new_pid, z.new_code, z.new_qid, z.student_answer,
       z.is_correct, z.obtain_score, z.error_reason, z.error_type, z.knowledge_points,
       z.solution_steps, z.alternative_solutions, z.feedback, z.create_time,
       z.update_time, z.grade_status
FROM (
    SELECT t.new_pid, t.student_code AS new_code, mq.new_qid, a.*,
           2130900000000100000 + t.seq * 2000
               + CAST(ROW_NUMBER() OVER (PARTITION BY t.seq ORDER BY a.question_id, a.id) AS SIGNED) AS new_aid
    FROM t_student_answer a
    JOIN tmp_seed_practice t ON t.src_id = a.exam_activity_id AND a.student_code = t.src_code
    JOIN tmp_seed_question mq ON mq.seq = t.seq AND mq.src_qid = a.question_id
) z
LEFT JOIN t_student_answer x ON x.id = z.new_aid
WHERE x.id IS NULL;

-- ---------------------------------------------------------------------------
-- 6. 题目—知识点关联（源卷未建立关联时为空操作）
-- ---------------------------------------------------------------------------
INSERT INTO t_question_knowledge (question_id, knowledge_id, is_primary, mastery_level,
                                  tenant_id, status, create_time, update_time, deleted)
SELECT mq.new_qid, k.knowledge_id, k.is_primary, k.mastery_level,
       k.tenant_id, k.status, k.create_time, k.update_time, k.deleted
FROM t_question_knowledge k
JOIN tmp_seed_question mq ON mq.src_qid = k.question_id
LEFT JOIN t_question_knowledge x ON x.question_id = mq.new_qid AND x.knowledge_id = k.knowledge_id
WHERE x.id IS NULL;

-- ---------------------------------------------------------------------------
-- 7. 班级人数（与 t_class_user 实际在读学生数对齐）
-- ---------------------------------------------------------------------------
UPDATE t_class c
SET c.current_student_count = (
    SELECT COUNT(*) FROM t_class_user m
    WHERE m.class_id = c.id AND m.role_type = 'STUDENT' AND m.status = 1
)
WHERE c.id = @class AND c.tenant_id = @tenant
  AND c.current_student_count <> (
    SELECT COUNT(*) FROM t_class_user m
    WHERE m.class_id = @class AND m.role_type = 'STUDENT' AND m.status = 1
);

DROP TEMPORARY TABLE IF EXISTS tmp_seed_question;
DROP TEMPORARY TABLE IF EXISTS tmp_seed_practice;

-- ---------------------------------------------------------------------------
-- 8. 结果自检（只读）
-- ---------------------------------------------------------------------------
SELECT u.id, u.user_name, u.role, u.tenant_id, m.class_id, m.role_type
FROM t_user u
LEFT JOIN t_class_user m ON m.user_id = u.id AND m.class_id = @class
WHERE u.id IN (@src, @wang, @li)
ORDER BY u.id;

SELECT p.student_code, COUNT(DISTINCT p.id) AS papers, COUNT(a.id) AS answers,
       SUM(a.grade_status = 'correct') AS correct,
       SUM(a.grade_status = 'wrong') AS wrong,
       SUM(a.grade_status = 'blank') AS blank
FROM t_practice p
JOIN t_student_answer a ON a.exam_activity_id = p.id AND a.student_code = p.student_code
WHERE p.tenant_id = @tenant AND p.deleted = 0 AND p.finish_time IS NOT NULL
  AND COALESCE(p.exam_time, p.finish_time) >= '2026-12-01'
  AND COALESCE(p.exam_time, p.finish_time) < '2026-12-16'
GROUP BY p.student_code;

-- =============================================================================
-- 回滚（仅作为文本保留，不要随脚本执行）
--
-- DELETE FROM t_student_answer
--  WHERE exam_activity_id BETWEEN 2130900000000000101 AND 2130900000000000106;
-- DELETE FROM t_question
--  WHERE exam_activity_id BETWEEN 2130900000000000101 AND 2130900000000000106;
-- DELETE FROM t_question_knowledge
--  WHERE question_id BETWEEN 2130900000000000000 AND 2130900000000009999;
-- DELETE FROM t_practice
--  WHERE id BETWEEN 2130900000000000101 AND 2130900000000000106;
-- DELETE FROM t_class_user
--  WHERE class_id = 88 AND user_id IN (2067904837332308473, 2067904837332308474);
-- DELETE FROM t_student_info
--  WHERE user_id IN (2067904837332308473, 2067904837332308474);
-- DELETE FROM t_user
--  WHERE id IN (2067904837332308473, 2067904837332308474);
-- UPDATE t_class SET current_student_count = 1 WHERE id = 88;
-- =============================================================================
