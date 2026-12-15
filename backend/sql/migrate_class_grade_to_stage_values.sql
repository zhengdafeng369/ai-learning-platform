-- 班级与课程年级从编码（G1/C2/H1）统一为「学段+年级」组合值，与学生年级口径一致。
-- PRIMARY_5 是历史脏值，按五年级处理（演示班·五年级数学）。

UPDATE t_class SET grade_code = CASE grade_code
    WHEN 'G1' THEN '小学一年级' WHEN 'G2' THEN '小学二年级' WHEN 'G3' THEN '小学三年级'
    WHEN 'G4' THEN '小学四年级' WHEN 'G5' THEN '小学五年级' WHEN 'G6' THEN '小学六年级'
    WHEN 'C1' THEN '初中一年级' WHEN 'C2' THEN '初中二年级' WHEN 'C3' THEN '初中三年级'
    WHEN 'H1' THEN '高中一年级' WHEN 'H2' THEN '高中二年级' WHEN 'H3' THEN '高中三年级'
    WHEN 'PRIMARY_5' THEN '小学五年级'
    ELSE grade_code END
WHERE grade_code IN ('G1', 'G2', 'G3', 'G4', 'G5', 'G6', 'C1', 'C2', 'C3', 'H1', 'H2', 'H3', 'PRIMARY_5');

UPDATE t_course SET grade_code = CASE grade_code
    WHEN 'G1' THEN '小学一年级' WHEN 'G2' THEN '小学二年级' WHEN 'G3' THEN '小学三年级'
    WHEN 'G4' THEN '小学四年级' WHEN 'G5' THEN '小学五年级' WHEN 'G6' THEN '小学六年级'
    WHEN 'C1' THEN '初中一年级' WHEN 'C2' THEN '初中二年级' WHEN 'C3' THEN '初中三年级'
    WHEN 'H1' THEN '高中一年级' WHEN 'H2' THEN '高中二年级' WHEN 'H3' THEN '高中三年级'
    WHEN 'PRIMARY_5' THEN '小学五年级'
    ELSE grade_code END
WHERE grade_code IN ('G1', 'G2', 'G3', 'G4', 'G5', 'G6', 'C1', 'C2', 'C3', 'H1', 'H2', 'H3', 'PRIMARY_5');
