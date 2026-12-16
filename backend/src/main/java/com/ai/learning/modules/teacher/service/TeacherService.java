package com.ai.learning.modules.teacher.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.teacher.dto.TeacherDTO;
import com.ai.learning.modules.teacher.dto.TeacherQueryDTO;
import com.ai.learning.modules.teacher.vo.TeacherVO;

/**
 * 教师管理服务契约：教师档案与账号的查询、增删改、批量导入与密码重置。
 *
 * <p>教师数据同时分布在用户表（登录账号）与教师档案表（薪酬、科目信息），
 * 实现类负责两者的同步写入与租户归属校验；删除为逻辑删除，
 * 已产生课时记录的教师不应物理删除。</p>
 */
public interface TeacherService {

    /** 教师分页，支持按姓名、学科、状态与机构筛选，具体条件见 {@link TeacherQueryDTO}。 */
    PageResult<TeacherVO> pageQuery(TeacherQueryDTO query);

    /** 教师筛选下拉项，附带学科与所属机构名，便于跨机构同名教师区分。 */
    record FilterTeacher(String id, String name, String subject, String tenantName) {}

    /** 教师筛选下拉数据，管理员可跨机构，机构账号只返回本机构教师。 */
    java.util.List<FilterTeacher> filterOptions();

    /** 教师详情，包含账号信息与课时/学生统计，越权或不存在时抛业务异常。 */
    TeacherVO getDetail(Long id);

    /** 新增教师：同时创建登录账号与教师档案，初始密码有格式要求。 */
    void addTeacher(TeacherDTO dto);

    /**
     * 批量导入教师，所有教师归入同一机构。
     *
     * @param tenantId 目标机构，为空时取当前上下文机构
     */
    void importTeachers(Long tenantId, java.util.List<TeacherDTO> teachers);

    /** 编辑教师信息，已结算或已停用的教师可能被限制修改关键字段。 */
    void updateTeacher(TeacherDTO dto);

    /** 删除教师（逻辑删除），存在未结清课时等情况时由实现层决定是否拒绝。 */
    void deleteTeacher(Long id);

    /**
     * 重置教师密码。
     *
     * @param newPassword 新密码，为空时使用实现层的默认规则
     */
    void resetPassword(Long id, String newPassword);

    /** 教师精简列表，用于下拉选择等场景。 */
    PageResult<TeacherVO> list();
}