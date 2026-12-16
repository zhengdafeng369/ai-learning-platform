package com.ai.learning.modules.tenant.controller;

import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import javax.validation.constraints.Email;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
import javax.validation.constraints.Pattern;

/**
 * 机构自助维护「机构基本信息」：名称、联系人、联系电话/邮箱、地址，并回显各项容量用量。
 *
 * <p>机构 ID 只从登录态（TenantContext）取得，不接受前端传参，避免越权改到别的机构；
 * 平台侧不通过本接口，走 TenantController。仅对 status=1 且 deleted=0 的机构可读可写，
 * 停用或已删除的机构直接报「所属机构不存在或已停用」。
 * 展示的联系人姓名在为空时会回退到最近一次审批通过的入驻申请上的申请人，便于刚入驻的机构补全资料。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/institution/profile")
public class InstitutionProfileController {
    private final JdbcTemplate db;
    private final com.ai.learning.modules.tenant.service.InstitutionCapacity capacity;

    /**
     * 机构资料编辑表单；tenantCode、status、各项上限不可通过此表单修改，只能由平台调整套餐。
     */
    public record Edit(@NotBlank @Size(max=100) String tenantName, @Size(max=50) String contactName,
                       @Size(max=30) @Pattern(regexp="^$|[+0-9][0-9 ()-]{4,29}$", message="联系电话格式不正确") String contactPhone, @Email @Size(max=100) String contactEmail,
                       @Size(max=255) String address) {}
    /**
     * 容量用量快照：已用值与上限值并列，上限为 null 表示该机构不限。
     */
    public record Capacity(int students, Integer studentLimit, int teachers, Integer teacherLimit,
                           int calls, Integer apiCallLimit, int storageMb, Integer storageLimit) {}
    /**
     * 机构资料视图：编码与状态只读，容量部分为实时统计（每次读取都现算，不缓存）。
     */
    public record Profile(String tenantCode, int status, Edit details, Capacity capacity) {}

    /**
     * 读取本机构资料与当前容量用量。
     *
     * @throws BusinessException 当前登录账号未绑定机构时
     */
    @GetMapping
    public Result<Profile> get() {
        return Result.success(profile(tenantId()));
    }

    /**
     * 更新本机构资料（空白字符串会被 strip 后写入），成功返回最新资料与容量。
     *
     * <p>更新条件带 status=1，机构被平台停用后此处不会产生任何写入。
     *
     * @throws BusinessException 未绑定机构，或机构不存在/已停用
     */
    @PutMapping
    public Result<Profile> update(@Valid @RequestBody Edit edit) {
        long tenant = tenantId();
        db.update("""
                UPDATE t_tenant SET tenant_name=?,contact_name=?,contact_phone=?,contact_email=?,address=?
                WHERE id=? AND deleted=0 AND status=1
                """, edit.tenantName().strip(), clean(edit.contactName()), clean(edit.contactPhone()),
                clean(edit.contactEmail()), clean(edit.address()), tenant);
        return Result.success(profile(tenant));
    }

    private Profile profile(long tenant) {
        var usage = capacity.usage(tenant);
        return db.query("""
                SELECT t.tenant_code,t.status,t.tenant_name,
                    COALESCE(NULLIF(TRIM(t.contact_name),''), (SELECT a.admin_name FROM t_cooperation_application a
                        WHERE a.tenant_id=t.id AND a.status='APPROVED' ORDER BY a.reviewed_at DESC LIMIT 1)),
                    t.contact_phone,t.contact_email,t.address,t.student_limit,t.teacher_limit,t.api_call_limit,t.storage_limit
                FROM t_tenant t WHERE t.id=? AND t.deleted=0 AND t.status=1
                """, (rs, i) -> new Profile(rs.getString(1), rs.getInt(2),
                new Edit(rs.getString(3),rs.getString(4),rs.getString(5),rs.getString(6),rs.getString(7)),
                new Capacity(usage.students(), rs.getObject(8, Integer.class), usage.teachers(), rs.getObject(9, Integer.class),
                        usage.calls(), rs.getObject(10, Integer.class), usage.storageMb(), rs.getObject(11, Integer.class))), tenant)
                .stream().findFirst().orElseThrow(() -> new BusinessException("所属机构不存在或已停用"));
    }

    private long tenantId() {
        Long id = TenantContext.getTenantId();
        if (id == null || id <= 0) throw new BusinessException("当前账号没有所属机构");
        return id;
    }

    private String clean(String value) {
        return value == null ? "" : value.strip();
    }
}
