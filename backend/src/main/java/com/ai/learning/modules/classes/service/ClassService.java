package com.ai.learning.modules.classes.service;

import com.ai.learning.modules.course.service.ScheduleConflicts;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.classRecord.vo.ClassStudentVO;
import com.ai.learning.modules.classes.dto.ClassCreateDTO;
import com.ai.learning.modules.classes.entity.StudentClass;
import com.ai.learning.modules.classes.vo.ClassVO;
import com.baomidou.mybatisplus.extension.service.IService;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface ClassService extends IService<StudentClass> {
    ScheduleConflicts.Preview previewSchedule(ClassCreateDTO dto);
    List<String> getClassNameList();
    PageResult<StudentClass> pageQuery(Integer pageNum, Integer pageSize, String className, String gradeCode, Integer status);
    void addClass(StudentClass entity);
//    void updateClass(StudentClass entity);

    @Transactional(rollbackFor = Exception.class)
    void updateClassWithDetails(ClassCreateDTO dto);

    void deleteClass(Long id);
    void addClassWithDetails(ClassCreateDTO dto);

    ClassVO getDetail(Long id);
    // ClassService.java
    void generatePlan(Long classId);

    List<ClassStudentVO> getClassStudents(Long classId);
}