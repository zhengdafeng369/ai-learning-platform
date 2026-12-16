package com.ai.learning.modules.course.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.course.dto.CourseScheduleDTO;
import com.ai.learning.modules.course.entity.CourseSchedule;
import com.ai.learning.modules.course.vo.CourseScheduleVO;

/**
 * 排课领域服务契约，覆盖课表查询、排课增删改与状态流转。
 *
 * <p>实现类负责权限校验（管理员/任课教师）、租户隔离、并发加锁与事务边界；
 * 调用方只需关注业务入参。写操作多数带 {@code @Transactional}，
 * 状态流转失败会抛 {@code BusinessException} 并回滚。</p>
 */
public interface CourseScheduleService {

    /**
     * 课表分页，按学生姓名、教师姓名、星期与状态筛选。
     *
     * <p>仅管理员可调用，非管理员直接抛业务异常；教师请走计划页或我的课表入口。</p>
     *
     * @param weekDay 星期，1 至 7，空表示不筛选
     * @param status  排课状态，空表示不筛选
     */
    PageResult<CourseScheduleVO> pageQuery(Integer pageNum, Integer pageSize, String studentName, String teacherName, Integer weekDay, Integer status);

    /**
     * 课次详情，含参与名单等展示字段。
     *
     * @throws com.ai.learning.framework.exception.BusinessException 课次不存在、跨机构或超出教师可见范围
     */
    CourseScheduleVO getDetail(Long id);

    /**
     * 新增排课。
     *
     * <p>仅管理员可调用；先按租户加分布式锁再校验教师/学生/班级归属与时间冲突，
     * 新排课状态固定为 0（待上课）。</p>
     *
     * @throws com.ai.learning.framework.exception.BusinessException 参与方跨机构、班级不存在或时间冲突
     */
    void add(CourseScheduleDTO dto);

    /**
     * 编辑排课或执行状态流转。
     *
     * <p>{@code dto.operateType} 为空时按普通编辑处理（仅管理员）；
     * 为 START/COMPLETE 时教师只能操作自己的课。已完成课次不可修改，
     * 已签到课次只能下课或登记请假，状态 3 必须先调课或取消。</p>
     */
    void update(CourseScheduleDTO dto);

    /**
     * 学生本人为指定课次提交请假申请。
     *
     * <p>只允许学生身份调用，事由必填且不超过 200 字；仅可对未结束的具体课次请假，
     * 重复提交幂等返回，不报错。写入后会同步更新请假名单字段。</p>
     */
    void requestStudentLeave(Long scheduleId, String reason);

    /**
     * 删除排课。
     *
     * <p>仅管理员可调用；已签到（1）与已完成（4）的课次禁止删除，
     * 避免上课记录与教师薪资断链。</p>
     */
    void delete(Long id);

    /** 删除排课的兼容别名，语义与 {@link #delete(Long)} 完全一致。 */
    void removeById(Long id);

    /**
     * 按主键读取排课实体原始数据。
     *
     * <p>不做租户与可见范围校验，仅供服务内部流程使用；
     * 对外展示请用 {@link #getDetail(Long)}。</p>
     *
     * @return 不存在时返回 null
     */
    CourseSchedule getById(Long id);

    /**
     * 计划页分页查询，支持按班级、日期区间、状态与教师筛选。
     *
     * <p>教师身份会被自动收窄到本人课程；管理员可跨机构查看。</p>
     *
     * @param startDate 起始日期，格式 yyyy-MM-dd
     * @param endDate   结束日期，格式 yyyy-MM-dd，不得早于起始日期
     * @throws com.ai.learning.framework.exception.BusinessException 日期格式非法或区间倒置
     */
    PageResult<CourseScheduleVO> planPageQuery(Integer pageNum, Integer pageSize, Long classId, String startDate, String endDate, Integer status, String teacherName, Long teacherId);

    /** 计划页名单条目：学生 ID 以字符串返回，{@code onLeave} 表示该生本次已请假。 */
    record PlanStudent(String id, String name, boolean enrolled, boolean onLeave) {}

    /**
     * 指定课次的参与学生名单，含请假标记。
     *
     * <p>已签到/已完成以实际上课记录为准，其余状态按班级成员加单学生快照。</p>
     */
    java.util.List<PlanStudent> planStudents(Long id);

    /** 任课教师下拉项，附带教师所属机构名称，供管理员区分同名教师。 */
    record PlanTeacherOption(String id, String name, String tenantName) {}

    /** 全量任课教师下拉，管理员专用。 */
    java.util.List<PlanTeacherOption> planTeacherOptions();

    /** 调课候选教师，限定为课次所属机构内在职教师。 */
    record TeacherOption(String id, String name) {}

    /** 指定课次可调换的教师列表，管理员专用。 */
    java.util.List<TeacherOption> planTeachers(Long id);
}