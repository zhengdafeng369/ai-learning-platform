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

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/institution/profile")
public class InstitutionProfileController {
    private final JdbcTemplate db;
    private final com.ai.learning.modules.tenant.service.InstitutionCapacity capacity;

    public record Edit(@NotBlank @Size(max=100) String tenantName, @Size(max=50) String contactName,
                       @Size(max=30) @Pattern(regexp="^$|[+0-9][0-9 ()-]{4,29}$", message="联系电话格式不正确") String contactPhone, @Email @Size(max=100) String contactEmail,
                       @Size(max=255) String address) {}
    public record Capacity(int students, Integer studentLimit, int teachers, Integer teacherLimit,
                           int calls, Integer apiCallLimit, int storageMb, Integer storageLimit) {}
    public record Profile(String tenantCode, int status, Edit details, Capacity capacity) {}

    @GetMapping
    public Result<Profile> get() {
        return Result.success(profile(tenantId()));
    }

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
