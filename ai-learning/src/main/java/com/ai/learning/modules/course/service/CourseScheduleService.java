package com.ai.learning.modules.course.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.course.dto.CourseScheduleDTO;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.course.vo.CourseScheduleVO;

public interface CourseScheduleService {
    PageResult<CourseScheduleVO> pageQuery(Integer pageNum, Integer pageSize, String studentName, String teacherName, Integer weekDay, Integer status);
    CourseScheduleVO getDetail(Long id);
    void add(CourseScheduleDTO dto);
    void update(CourseScheduleDTO dto);

    void requestStudentLeave(Long scheduleId, String reason);
    void delete(Long id);
    void removeById(Long id);
    CourseSchedule getById(Long id);
    PageResult<CourseScheduleVO> planPageQuery(Integer pageNum, Integer pageSize, Long classId, String startDate, String endDate, Integer status, String teacherName, Long teacherId);

    record PlanStudent(String id, String name, boolean enrolled, boolean onLeave) {}
    java.util.List<PlanStudent> planStudents(Long id);

    record PlanTeacherOption(String id, String name, String tenantName) {}
    java.util.List<PlanTeacherOption> planTeacherOptions();

    record TeacherOption(String id, String name) {}
    java.util.List<TeacherOption> planTeachers(Long id);
}