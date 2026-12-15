-- 年级改用「学段+年级」组合值：一年级 → 小学一年级，初一 → 初中一年级，高一 → 高中一年级
-- 只改旧写法，已是组合值或为空的行不受影响；t_user 与 t_student_info 都存有年级，需同步。

UPDATE t_student_info SET grade = CASE grade
    WHEN '一年级' THEN '小学一年级' WHEN '二年级' THEN '小学二年级' WHEN '三年级' THEN '小学三年级'
    WHEN '四年级' THEN '小学四年级' WHEN '五年级' THEN '小学五年级' WHEN '六年级' THEN '小学六年级'
    WHEN '初一' THEN '初中一年级' WHEN '初二' THEN '初中二年级' WHEN '初三' THEN '初中三年级'
    WHEN '高一' THEN '高中一年级' WHEN '高二' THEN '高中二年级' WHEN '高三' THEN '高中三年级'
    ELSE grade END
WHERE grade IN ('一年级', '二年级', '三年级', '四年级', '五年级', '六年级',
                '初一', '初二', '初三', '高一', '高二', '高三');

UPDATE t_user SET grade = CASE grade
    WHEN '一年级' THEN '小学一年级' WHEN '二年级' THEN '小学二年级' WHEN '三年级' THEN '小学三年级'
    WHEN '四年级' THEN '小学四年级' WHEN '五年级' THEN '小学五年级' WHEN '六年级' THEN '小学六年级'
    WHEN '初一' THEN '初中一年级' WHEN '初二' THEN '初中二年级' WHEN '初三' THEN '初中三年级'
    WHEN '高一' THEN '高中一年级' WHEN '高二' THEN '高中二年级' WHEN '高三' THEN '高中三年级'
    ELSE grade END
WHERE grade IN ('一年级', '二年级', '三年级', '四年级', '五年级', '六年级',
                '初一', '初二', '初三', '高一', '高二', '高三');
