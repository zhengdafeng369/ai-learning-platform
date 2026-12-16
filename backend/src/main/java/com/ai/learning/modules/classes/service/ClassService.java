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

/**
 * 班级领域服务契约，覆盖班级增删改查、成员同步与按周规则批量排课。
 *
 * <p>继承 {@link IService} 复用基础 CRUD，但业务入口应走本接口的方法：
 * 它们负责租户隔离、成员差异同步、排课冲突校验与事务边界。写操作失败会抛
 * {@code BusinessException} 并整体回滚。</p>
 */
public interface ClassService extends IService<StudentClass> {

    /**
     * 排课预查：返回教室与学生的冲突提示，不写库也不校验权限。
     *
     * @param dto 含班级 ID、起止日期、每周时段与教室；{@code weekDays} 为空时表示
     *            仅检查已有班级的现有排课
     */
    ScheduleConflicts.Preview previewSchedule(ClassCreateDTO dto);

    /** 班级名称列表，供下拉框使用，按当前租户范围返回未删除班级。 */
    List<String> getClassNameList();

    /** 班级分页，{@code status} 为空表示不筛选状态。 */
    PageResult<StudentClass> pageQuery(Integer pageNum, Integer pageSize, String className, String gradeCode, Integer status);

    /** 新增班级主体（简单版），不处理成员与排课；完整创建请用 {@link #addClassWithDetails(ClassCreateDTO)}。 */
    void addClass(StudentClass entity);
//    void updateClass(StudentClass entity);

    /**
     * 更新班级及其成员与排课规则。
     *
     * <p>方法级事务：成员差异同步、费用更新与排课重算在同一事务内完成，
     * 任一步失败整体回滚。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    void updateClassWithDetails(ClassCreateDTO dto);

    /**
     * 删除班级。
     *
     * <p>已产生上课记录的班级应谨慎处理，删除会影响班级成员与历史排课的可读性；
     * 具体约束由实现类校验。</p>
     */
    void deleteClass(Long id);

    /**
     * 新建班级并一次性写入成员、教师费用与排课。
     *
     * @throws com.ai.learning.framework.exception.BusinessException 班级名重复、学生超出名额或排课冲突
     */
    void addClassWithDetails(ClassCreateDTO dto);

    /** 班级详情，含成员、教师与每周时段，越权或不存在时抛业务异常。 */
    ClassVO getDetail(Long id);

    /** 按班级已配置的每周时段与起止日期补齐上课计划，可重复调用（已存在的课次不会重复生成）。 */
    // ClassService.java
    void generatePlan(Long classId);

    /** 班级学生名单，用于上课记录与点名页展示。 */
    List<ClassStudentVO> getClassStudents(Long classId);
}