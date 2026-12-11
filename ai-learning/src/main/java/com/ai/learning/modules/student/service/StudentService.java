package com.ai.learning.modules.student.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.student.dto.StudentDTO;
import com.ai.learning.modules.student.dto.StudentQueryDTO;
import com.ai.learning.modules.student.vo.StudentVO;

import java.util.List;

public interface StudentService {
    PageResult<StudentVO> pageQuery(StudentQueryDTO query);
    StudentVO getDetail(Long id);
    void addStudent(StudentDTO dto);
    void importStudents(List<StudentDTO> students);
    void updateStudent(StudentDTO dto);
    void deleteStudent(Long id);
    void resetPassword(Long id, String newPassword);

    List<Long> getStudentIdsByClassId(Long classId);
}