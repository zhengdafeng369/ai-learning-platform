package com.ai.learning.modules.classRecord.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.classRecord.entity.ClassRecord;
import com.ai.learning.modules.classRecord.vo.ClassRecordVO;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

public interface ClassRecordService {
    PageResult<ClassRecordVO> pageQuery(Integer pageNum, Integer pageSize, Long classId, Integer status, Long scheduleId);
    void createRecordsFromSchedule(Long scheduleId, LocalDate courseDate);
    void sign(Long id);
    void recordAbsence(Long id);
    void complete(Long id, String performance, Integer homeworkDone);
    void cancel(Long id, String reason);
    void leave(Long id, String reason);
    void reschedule(Long id, LocalDate newDate, String newStartTime, String newEndTime,
                    Long newTeacherId, String newClassroom, String reason);
    void saveSummary(Long scheduleId, Long classId, LocalDate courseDate,
                     String teachingSummary, String homeworkAssigned, String teacherRemark);

    /**
     * 批量插入上课记录
     */
    void batchInsert(List<ClassRecord> records);

    /**
     * 更新缺勤状态（已签到后请假）
     * @param scheduleId 课程计划ID
     * @param studentIds 请假学生ID集合
     */
    void updateAbsentStatus(Long scheduleId, Set<Long> studentIds);

    ClassRecordVO getDetail(Long id);
}