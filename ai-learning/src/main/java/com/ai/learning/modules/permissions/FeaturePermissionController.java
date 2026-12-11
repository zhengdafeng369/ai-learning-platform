package com.ai.learning.modules.permissions;

import com.ai.learning.framework.response.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class FeaturePermissionController {
    private final FeaturePermissions permissions;

    @GetMapping("/api/permissions/me")
    public Result<FeaturePermissions.Effective> current() {
        return Result.success(permissions.current());
    }

    @GetMapping("/api/saas/permissions/{role}")
    public Result<List<FeaturePermissions.Item>> list(@PathVariable String role) {
        return Result.success(permissions.list(role));
    }

    @PutMapping("/api/saas/permissions/{role}")
    public Result<Void> update(@PathVariable String role, @RequestBody FeaturePermissions.Update change) {
        permissions.update(role, change);
        return Result.success();
    }
}
