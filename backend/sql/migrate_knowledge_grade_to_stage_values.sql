-- 知识库与教材年级从「一年级/七年级/高一」写法统一为「学段+年级」组合值，与学生、班级口径一致。
-- 空值与无法识别的值保持原样（t_knowledge_point 有 3 条空字符串、494 条 NULL）。

UPDATE t_knowledge_directory SET grade = CASE grade
    WHEN '一年级' THEN '小学一年级' WHEN '二年级' THEN '小学二年级' WHEN '三年级' THEN '小学三年级'
    WHEN '四年级' THEN '小学四年级' WHEN '五年级' THEN '小学五年级' WHEN '六年级' THEN '小学六年级'
    WHEN '七年级' THEN '初中一年级' WHEN '八年级' THEN '初中二年级' WHEN '九年级' THEN '初中三年级'
    WHEN '高一' THEN '高中一年级' WHEN '高二' THEN '高中二年级' WHEN '高三' THEN '高中三年级'
    ELSE grade END
WHERE grade IN ('一年级', '二年级', '三年级', '四年级', '五年级', '六年级',
                '七年级', '八年级', '九年级', '高一', '高二', '高三');

UPDATE t_knowledge_point SET grade = CASE grade
    WHEN '一年级' THEN '小学一年级' WHEN '二年级' THEN '小学二年级' WHEN '三年级' THEN '小学三年级'
    WHEN '四年级' THEN '小学四年级' WHEN '五年级' THEN '小学五年级' WHEN '六年级' THEN '小学六年级'
    WHEN '七年级' THEN '初中一年级' WHEN '八年级' THEN '初中二年级' WHEN '九年级' THEN '初中三年级'
    WHEN '高一' THEN '高中一年级' WHEN '高二' THEN '高中二年级' WHEN '高三' THEN '高中三年级'
    ELSE grade END
WHERE grade IN ('一年级', '二年级', '三年级', '四年级', '五年级', '六年级',
                '七年级', '八年级', '九年级', '高一', '高二', '高三');
