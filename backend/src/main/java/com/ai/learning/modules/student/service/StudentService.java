package com.ai.learning.modules.student.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.student.dto.StudentDTO;
import com.ai.learning.modules.student.dto.StudentQueryDTO;
import com.ai.learning.modules.student.vo.StudentVO;

import java.util.List;

/**
 * 机构内学生的增删改查、批量导入与密码重置。
 *
 * <p>学生账号存在 t_user（role=STUDENT、userType=INSTITUTION），年级/地址/入学时间等落在
 * t_student_info，二者成对维护。可见范围由 StaffAccess 决定：机构管理员看全机构，
 * 教师只能看与自己有关联的学生；所有写操作都要求机构管理员。
 * 年级必须是 12 个「学段+年级」组合值之一（旧写法会先经 GradeCatalog 归一）。
 */
public interface StudentService {
    /**
     * 分页查询机构内学生：按可见范围过滤，姓名模糊、手机号精确，年级与身份证为精确匹配
     * （身份证需管理员权限才会参与筛选）。
     */
    PageResult<StudentVO> pageQuery(StudentQueryDTO query);
    /**
     * 学生详情；身份证、生日、地址等敏感字段仅对机构管理员返回。
     *
     * @throws com.ai.learning.framework.exception.BusinessException 学生不存在或不在当前可见范围
     */
    StudentVO getDetail(Long id);
    /**
     * 新增学生：创建登录账号并占学生名额，同时写入学生档案。
     * 初始密码需满足注册密码规则，手机号必填且唯一。
     *
     * @throws com.ai.learning.framework.exception.BusinessException 非机构管理员、密码/手机号/身份证不合规、年级无效、名额已满
     */
    void addStudent(StudentDTO dto);
    /**
     * 批量导入学生：同一事务内逐行创建，任一行失败整批回滚，异常信息带行号（表头算第 1 行）。
     * 单批 1~100 人、批内手机号不可重复、批内必须属于同一机构。
     */
    void importStudents(List<StudentDTO> students);
    /**
     * 编辑学生：同步更新账号与学生档案（缺档案时补建）；若学生原为停用状态且本次恢复启用，
     * 会重新校验机构学生名额。
     */
    void updateStudent(StudentDTO dto);
    /**
     * 删除学生：逻辑删除账号（档案保留），不会级联清理练习与班级关系，
     * 需由后续业务自行判断账号是否已删除。
     */
    void deleteStudent(Long id);
    /**
     * 重置学生密码：新密码需满足注册密码规则，直接覆盖不校验旧密码，仅机构管理员可调用。
     */
    void resetPassword(Long id, String newPassword);
    /**
     * 设置学生端登录开关（C）：默认关闭，仅机构/平台管理员可调用。
     * 开启后仍需学生端总开关（A）与所属机构开关（B，独立学生除外）同时开启才能登录。
     */
    void setStudentAccess(Long id, Boolean enabled);

    /**
     * 按班级查在班学生 ID 列表（班级成员状态为正常且角色为学生），供排课、发布练习等场景使用。
     */
    List<Long> getStudentIdsByClassId(Long classId);
}