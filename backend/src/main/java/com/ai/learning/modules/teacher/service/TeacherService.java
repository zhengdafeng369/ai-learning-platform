package com.ai.learning.modules.teacher.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.teacher.dto.TeacherDTO;
import com.ai.learning.modules.teacher.dto.TeacherQueryDTO;
import com.ai.learning.modules.teacher.vo.TeacherVO;

public interface TeacherService {
    PageResult<TeacherVO> pageQuery(TeacherQueryDTO query);
    record FilterTeacher(String id, String name, String subject, String tenantName) {}
    java.util.List<FilterTeacher> filterOptions();
    TeacherVO getDetail(Long id);
    void addTeacher(TeacherDTO dto);
    void importTeachers(Long tenantId, java.util.List<TeacherDTO> teachers);
    void updateTeacher(TeacherDTO dto);
    void deleteTeacher(Long id);
    void resetPassword(Long id, String newPassword);

    PageResult<TeacherVO> list();
}