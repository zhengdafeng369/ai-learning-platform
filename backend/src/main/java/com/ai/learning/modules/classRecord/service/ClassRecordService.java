package com.ai.learning.modules.classRecord.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.classRecord.entity.ClassRecord;
import com.ai.learning.modules.classRecord.vo.ClassRecordVO;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * 上课记录服务契约：按课次生成记录、推进出勤状态、登记异常并维护课堂总结。
 *
 * <p>记录粒度是「课次 × 学生」。签到、下课、请假、取消、调课等操作会同时影响
 * 排课状态与教师薪资，因此实现类内部统一使用租户锁 + 行锁，并在事务内完成；
 * 失败抛 {@code BusinessException} 回滚。</p>
 *
 * <p>权限边界：教师只能操作自己的课次，管理员按机构范围操作；具体校验在实现层。</p>
 */
public interface ClassRecordService {

    /**
     * 上课记录分页，可按班级、状态与课次筛选。
     */
    PageResult<ClassRecordVO> pageQuery(Integer pageNum, Integer pageSize, Long classId, Integer status, Long scheduleId);

    /**
     * 按排课计划生成该课次的全部学生上课记录。
     *
     * <p>名单来源与排课一致（班级在读学生加单学生），已请假学生在生成时即标记；
     * 重复调用不会为同一学生重复建记录。</p>
     */
    void createRecordsFromSchedule(Long scheduleId, LocalDate courseDate);

    /** 学生签到：记录实际开始时间，并把对应排课推进到已签到状态。 */
    void sign(Long id);

    /** 登记学生缺勤，用于已签到后才发现未到课的场景。 */
    void recordAbsence(Long id);

    /**
     * 确认下课并写入课堂表现。
     *
     * @param performance  学生课堂表现，可空
     * @param homeworkDone 作业完成情况，可空
     */
    void complete(Long id, String performance, Integer homeworkDone);

    /** 取消课次，必须填写原因；已签到或已完成的课次不允许取消。 */
    void cancel(Long id, String reason);

    /** 登记学生请假，必须填写原因，会影响课时与薪资结算口径。 */
    void leave(Long id, String reason);

    /**
     * 调课：把记录迁移到新的日期、时间、教师或教室。
     *
     * <p>会保留原始值快照并记录调课原因，同时校验新时段是否与教师/学生冲突。</p>
     */
    void reschedule(Long id, LocalDate newDate, String newStartTime, String newEndTime,
                    Long newTeacherId, String newClassroom, String reason);

    /** 保存课次级课堂总结，同一课次重复保存为覆盖更新。 */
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

    /** 上课记录详情，含课堂总结与学生出勤信息。 */
    ClassRecordVO getDetail(Long id);
}