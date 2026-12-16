package com.ai.learning.modules.user.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.user.dto.UserQueryDTO;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.vo.UserVO;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;

/**
 * 用户账号的写入口，除通用 CRUD 外负责账号相关的连带数据：编号生成、密码加密、
 * 租户归属校验与名额占用、教师/学生档案同步、多角色关联。
 *
 * <p>保存语义比较重（会写 t_user 之外的表），因此不要绕过本接口直接调 mapper 建账号。
 * 新增账号时必须提供 userType（INSTITUTION / INDEPENDENT / SAAS_ADMIN），
 * 机构用户会先校验套餐名额，独立用户则以自身 ID 作为 tenantId。
 */
public interface UserService extends IService<User> {

    /**
     * 新增用户：校验密码/手机号/邮箱/身份证，补 userNo，加密密码，解析 tenantId 与角色，
     * 机构用户占用名额，并按角色补建教师或学生档案。
     *
     * @throws BusinessException 用户类型为空/未知、密码或手机号不合规、机构名额已满、保存失败
     */
    boolean save(User entity);

    /**
     * 新增用户并同时分配角色关联（角色 ID 不存在会整体回滚）。
     */
    boolean saveWithRoles(User entity, List<Long> list);

    /**
     * 更新用户并按需重算名额：机构用户改角色、或从停用状态恢复时校验名额。
     * roleIds 为 null 表示不改角色，为空列表表示清空角色。
     */
    Boolean updateWithRoles(User entity, List<Long> roleIds);

    /**
     * 用户详情：附带角色 ID/名称列表，教师补科目与薪资等扩展字段，学生补年级与入学时间。
     *
     * @throws BusinessException 用户不存在
     */
    UserVO getDetail(Long id);

    /**
     * 用户分页查询：用户名模糊、手机号精确，角色为 ADMIN 时同时匹配 ADMIN/TENANT_ADMIN/
     * INSTITUTION_ADMIN；userType 支持 INSTITUTION / INDEPENDENT 两个分组值。
     */
    PageResult<UserVO> pageQuery(UserQueryDTO query);

    /**
     * 修改密码：校验旧密码后重新加密存储。
     *
     * @throws BusinessException 用户不存在或旧密码错误
     */
    void changePassword(Long userId, String oldPassword, String newPassword);
}