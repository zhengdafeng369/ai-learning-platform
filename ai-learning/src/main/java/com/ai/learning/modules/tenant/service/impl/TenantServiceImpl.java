package com.ai.learning.modules.tenant.service.impl;

import com.ai.learning.modules.auth.service.RegistrationSource;
import cn.hutool.core.bean.BeanUtil;
import com.ai.learning.framework.common.TenantContext;
import com.ai.learning.framework.exception.BusinessException;
import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.tenant.convert.TenantConvert;
import com.ai.learning.modules.tenant.dto.*;
import com.ai.learning.modules.tenant.entity.Tenant;
import com.ai.learning.modules.tenant.entity.Package;
import com.ai.learning.modules.tenant.mapper.TenantMapper;
import com.ai.learning.modules.tenant.mapper.PackageMapper;
import com.ai.learning.modules.tenant.service.TenantService;
import com.ai.learning.modules.tenant.vo.TenantVO;
import com.ai.learning.modules.user.entity.User;
import com.ai.learning.modules.user.mapper.UserMapper;
import com.ai.learning.modules.user.service.UserService;
import com.ai.learning.modules.user.vo.UserVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/**
 * 租户（机构）服务实现类
 *
 * @author system
 * @since 2026-06-15
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TenantServiceImpl extends ServiceImpl<TenantMapper, Tenant> implements TenantService {

    private final com.ai.learning.modules.billing.CooperationService cooperation;
    private final TenantMapper tenantMapper;
    private final PackageMapper packageMapper;
    private final com.ai.learning.modules.tenant.service.InstitutionCapacity capacity;
    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;  // ← 新增
    private final UserService userService;
    private final javax.validation.Validator validator;

    @Override
    public UserVO getAdminByTenantId(Long tenantId) {
        Long originalTenantId = TenantContext.getTenantId();
        try {
            // 临时切换到目标机构，绕过租户过滤
            TenantContext.setTenantId(tenantId);

            User admin = userMapper.selectOne(
                    new LambdaQueryWrapper<User>()
                            .eq(User::getTenantId, tenantId)
                            .eq(User::getRole, "ADMIN")
                            .last("LIMIT 1")
            );
            if (admin == null) {
                throw new BusinessException("该机构没有管理员");
            }
            UserVO vo = new UserVO();
            vo.setId(admin.getId());
            vo.setUserName(admin.getUserName());
            vo.setPhone(admin.getPhone());
            vo.setEmail(admin.getEmail());
            vo.setStatus(admin.getStatus());
            vo.setCreateTime(admin.getCreateTime());
            return vo;
        } finally {
            TenantContext.setTenantId(originalTenantId);
        }
    }

    @Override
    public void resetAdminPassword(Long tenantId, String newPassword) {
        Long originalTenantId = TenantContext.getTenantId();
        try {
            TenantContext.setTenantId(tenantId);

            User admin = userMapper.selectOne(
                    new LambdaQueryWrapper<User>()
                            .eq(User::getTenantId, tenantId)
                            .eq(User::getRole, "ADMIN")
                            .last("LIMIT 1")
            );
            if (admin == null) {
                throw new BusinessException("该机构没有管理员");
            }
            com.ai.learning.modules.auth.service.RegistrationRules.password(newPassword);
            String pwd = newPassword;
            admin.setPassword(passwordEncoder.encode(pwd));
            userMapper.updateById(admin);
            log.info("[机构管理] 重置管理员密码：机构ID={}, 管理员={}", tenantId, admin.getUserName());
        } finally {
            TenantContext.setTenantId(originalTenantId);
        }
    }
    // ==================== 查询 ====================

    @Override
    public PageResult<TenantVO> pageQuery(TenantQueryDTO query) {
        // 构建查询条件
        LambdaQueryWrapper<Tenant> wrapper = buildQueryWrapper(query);

        // 使用 MyBatis-Plus 原生分页
        Page<Tenant> page = new Page<>(query.getPageNum(), query.getPageSize());
        IPage<Tenant> resultPage = tenantMapper.selectPage(page, wrapper);

        // 转换为 VO 列表
        List<TenantVO> voList = resultPage.getRecords().stream()
                .map(this::toVO)
                .collect(Collectors.toList());

        if (com.ai.learning.framework.common.TenantContext.isPlatformAdmin()) {
            var settings = cooperation.settings(voList.stream().map(TenantVO::getId).toList());
            voList.forEach(vo -> vo.setCooperation(settings.get(vo.getId())));
        }

        // 构建返回结果（使用公用的 PageResult）
        PageResult<TenantVO> pageResult = new PageResult<>();
        pageResult.setRecords(voList);
        pageResult.setTotal(resultPage.getTotal());

        return pageResult;
    }

    @Override
    public TenantVO getDetail(Long id) {
        Tenant tenant = this.getById(id);
        if (tenant == null) {
            throw new BusinessException("租户不存在");
        }
        return toVO(tenant);
    }

    @Override
    public boolean isCodeAvailable(String tenantCode, Long excludeId) {
        LambdaQueryWrapper<Tenant> wrapper = new LambdaQueryWrapper<Tenant>()
                .eq(Tenant::getTenantCode, tenantCode)
                .ne(excludeId != null, Tenant::getId, excludeId);
        return this.count(wrapper) == 0;
    }

    // ==================== 新增 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TenantVO create(TenantCreateDTO dto) {
        com.ai.learning.modules.auth.service.RegistrationRules.password(dto.getAdminPassword());
        String adminName = StringUtils.hasText(dto.getAdminUserName()) ? dto.getAdminUserName().strip() : dto.getContactName();
        if (!StringUtils.hasText(adminName) || adminName.length() > 50) throw new BusinessException("请输入管理员姓名，最多 50 个字符");
        return createInstitution(dto, adminName, passwordEncoder.encode(dto.getAdminPassword()), RegistrationSource.PLATFORM_CREATED);
    }

    /** Share a capacity specification and roll back the entire batch if an account cannot be created. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void importInstitutions(Long packageId, java.util.List<TenantCreateDTO> institutions) {
        if (!TenantContext.isPlatformAdmin()) throw new BusinessException("仅超级管理员可批量新增机构");
        if (packageId == null) throw new BusinessException("请选择机构容量规格");
        if (institutions == null || institutions.isEmpty() || institutions.size() > 100)
            throw new BusinessException("每次导入 1 至 100 家机构");
        var phones = new java.util.HashSet<String>();
        for (int index = 0; index < institutions.size(); index++) {
            var institution = institutions.get(index);
            try {
                if (institution == null || (institution.getPackageId() != null && !packageId.equals(institution.getPackageId())))
                    throw new BusinessException("导入行必须使用本批容量规格");
                institution.setPackageId(packageId);
                if (!StringUtils.hasText(institution.getContactName())) throw new BusinessException("请输入联系人姓名");
                var violations = validator.validate(institution);
                if (!violations.isEmpty()) throw new BusinessException(violations.iterator().next().getMessage());
                if (!phones.add(institution.getContactPhone())) throw new BusinessException("文件中管理员手机号重复");
                create(institution);
            } catch (BusinessException | org.springframework.dao.DuplicateKeyException error) {
                String reason = error instanceof BusinessException ? error.getMessage() : "机构编码或管理员账号已存在";
                throw new BusinessException("第 " + (index + 2) + " 行：" + reason);
            }
        }
        log.info("机构批量导入完成，packageId={}，count={}", packageId, institutions.size());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TenantVO createReviewed(TenantCreateDTO dto, String adminName, String passwordHash) {
        if (!com.ai.learning.framework.common.TenantContext.isPlatformAdmin()
                || !StringUtils.hasText(adminName) || !StringUtils.hasText(passwordHash)) {
            throw new BusinessException("无权开通机构账号");
        }
        return createInstitution(dto, adminName, passwordHash, RegistrationSource.INSTITUTION_APPLICATION);
    }

    private TenantVO createInstitution(TenantCreateDTO dto, String adminName, String passwordHash, String registrationSource) {
        // 1. 校验套餐
        Package pkg = packageMapper.selectById(dto.getPackageId());
        if (pkg == null || pkg.getStatus() != 1) {
            throw new BusinessException("所选套餐不存在或已下架");
        }

        // 2. 校验编码唯一性
        String tenantCode = dto.getTenantCode();
        if (!StringUtils.hasText(tenantCode)) {
            tenantCode = generateTenantCode();
        } else {
            if (!isCodeAvailable(tenantCode, null)) {
                throw new BusinessException("租户编码已存在，请更换");
            }
        }

        // 3. 构建实体
        Tenant tenant = new Tenant();
        BeanUtil.copyProperties(dto, tenant);
        tenant.setTenantCode(tenantCode);
        tenant.setRegistrationSource(registrationSource);
        tenant.setStatus((byte) 1);
        tenant.setStudentLimit(pkg.getStudentLimit());
        tenant.setTeacherLimit(pkg.getTeacherLimit());
        tenant.setApiCallLimit(pkg.getApiCallLimit());
        tenant.setApiCallUsed(0);
        tenant.setStorageLimit(pkg.getStorageLimit());
        tenant.setExpireTime(LocalDateTime.now().plusMonths(1));
        tenant.setCreateTime(LocalDateTime.now());
        tenant.setUpdateTime(LocalDateTime.now());

        // 4. 保存
        boolean saved = this.save(tenant);
        if (!saved) {
            throw new BusinessException("创建租户失败");
        }

        log.info("新租户创建成功：{} (ID: {})", tenant.getTenantName(), tenant.getId());

// 新增：自动创建机构管理员账号


// 在 create 方法中
        User admin = new User();
        admin.setPassword(passwordHash);
        admin.setUserName(adminName == null ? "admin_" + dto.getContactPhone() : adminName);
        admin.setPhone(dto.getContactPhone());
        admin.setEmail(dto.getContactEmail());
        if (RegistrationSource.INSTITUTION_APPLICATION.equals(registrationSource)) {
            admin.setAddress(dto.getAddress());
        }
        admin.setTenantId(tenant.getId());
        admin.setRole("ADMIN");
        admin.setRegistrationSource(registrationSource);
        admin.setUserType("INSTITUTION");
        admin.setStatus((byte) 1);
        userService.save(admin);  // 走 UserServiceImpl，自动生成 userNo、加密密码、处理 tenantId

        log.info("机构管理员账号自动创建：{}（机构: {}）", admin.getUserName(), tenant.getTenantName());


        return toVO(tenant);
    }

    // ==================== 编辑 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TenantVO update(TenantUpdateDTO dto) {
        Tenant tenant = this.getById(dto.getId());
        if (tenant == null) {
            throw new BusinessException("租户不存在");
        }

        // 校验编码唯一性
        if (StringUtils.hasText(dto.getTenantCode())
                && !dto.getTenantCode().equals(tenant.getTenantCode())) {
            if (!isCodeAvailable(dto.getTenantCode(), dto.getId())) {
                throw new BusinessException("租户编码已存在，请更换");
            }
        }

        // 如果变更套餐
        if (dto.getPackageId() != null
                && !dto.getPackageId().equals(tenant.getPackageId())) {
            Package newPkg = packageMapper.selectById(dto.getPackageId());
            if (newPkg == null || newPkg.getStatus() != 1) {
                throw new BusinessException("目标套餐不存在或已下架");
            }
            tenant.setStudentLimit(newPkg.getStudentLimit());
            tenant.setTeacherLimit(newPkg.getTeacherLimit());
            tenant.setApiCallLimit(newPkg.getApiCallLimit());
            tenant.setStorageLimit(newPkg.getStorageLimit());
        }

        // 更新非空字段
        if (StringUtils.hasText(dto.getTenantName())) tenant.setTenantName(dto.getTenantName());
        if (StringUtils.hasText(dto.getTenantCode())) tenant.setTenantCode(dto.getTenantCode());
        if (dto.getContactName() != null) tenant.setContactName(dto.getContactName());
        if (dto.getContactPhone() != null) tenant.setContactPhone(dto.getContactPhone());
        if (dto.getContactEmail() != null) tenant.setContactEmail(dto.getContactEmail());
        if (dto.getAddress() != null) tenant.setAddress(dto.getAddress());
        if (dto.getProvince() != null) tenant.setProvince(dto.getProvince());
        if (dto.getCity() != null) tenant.setCity(dto.getCity());
        if (dto.getDistrict() != null) tenant.setDistrict(dto.getDistrict());
        if (dto.getStatus() != null) tenant.setStatus(dto.getStatus());
        if (dto.getRemark() != null) tenant.setRemark(dto.getRemark());
        tenant.setUpdateTime(LocalDateTime.now());

        this.updateById(tenant);
        log.info("租户信息更新成功：{} (ID: {})", tenant.getTenantName(), tenant.getId());
        return toVO(tenant);
    }

    // ==================== 删除 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteTenant(Long id) {
        Tenant tenant = this.getById(id);
        if (tenant == null) {
            throw new BusinessException("租户不存在");
        }
        this.removeById(id);
        log.info("租户已删除：{} (ID: {})", tenant.getTenantName(), id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void batchDelete(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new BusinessException("请选择要删除的租户");
        }
        this.removeByIds(ids);
        log.info("批量删除租户成功，数量：{}", ids.size());
    }

    // ==================== 状态操作 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void enable(Long id) {
        Tenant tenant = this.getById(id);
        if (tenant == null) throw new BusinessException("租户不存在");
        if (tenant.getStatus() == 1) throw new BusinessException("租户已是启用状态");
        tenant.setStatus((byte) 1);
        this.updateById(tenant);
        log.info("租户已启用：{} (ID: {})", tenant.getTenantName(), id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void disable(Long id) {
        Tenant tenant = this.getById(id);
        if (tenant == null) throw new BusinessException("租户不存在");
        if (tenant.getStatus() == 0) throw new BusinessException("租户已是禁用状态");
        tenant.setStatus((byte) 0);
        this.updateById(tenant);
        log.info("租户已禁用：{} (ID: {})", tenant.getTenantName(), id);
    }

    // ==================== 续费 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TenantVO renew(RenewDTO dto) {
        Tenant tenant = this.getById(dto.getTenantId());
        if (tenant == null) throw new BusinessException("租户不存在");

        LocalDateTime newExpireTime;
        if (tenant.getExpireTime() != null && tenant.getExpireTime().isAfter(LocalDateTime.now())) {
            newExpireTime = tenant.getExpireTime().plusMonths(dto.getMonths());
        } else {
            newExpireTime = LocalDateTime.now().plusMonths(dto.getMonths());
        }

        tenant.setExpireTime(newExpireTime);
        tenant.setStatus((byte) 1);
        this.updateById(tenant);

        log.info("租户续费成功：{}，续费{}个月，到期：{}", tenant.getTenantName(), dto.getMonths(), newExpireTime);
        return toVO(tenant);
    }

    // ==================== 升级套餐 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TenantVO upgradePackage(UpgradePackageDTO dto) {
        Tenant tenant = this.getById(dto.getTenantId());
        if (tenant == null) throw new BusinessException("租户不存在");

        Package targetPkg = packageMapper.selectById(dto.getTargetPackageId());
        if (targetPkg == null || targetPkg.getStatus() != 1) {
            throw new BusinessException("目标套餐不存在或已下架");
        }

        tenant.setPackageId(dto.getTargetPackageId());
        tenant.setStudentLimit(targetPkg.getStudentLimit());
        tenant.setTeacherLimit(targetPkg.getTeacherLimit());
        tenant.setApiCallLimit(targetPkg.getApiCallLimit());
        tenant.setStorageLimit(targetPkg.getStorageLimit());
        this.updateById(tenant);

        log.info("租户套餐升级成功：{} → {}", tenant.getTenantName(), targetPkg.getPackageName());
        return toVO(tenant);
    }

    // ==================== 私有方法 ====================

    /**
     * 构建查询条件
     */
    private LambdaQueryWrapper<Tenant> buildQueryWrapper(TenantQueryDTO query) {
        LambdaQueryWrapper<Tenant> wrapper = new LambdaQueryWrapper<>();

        if (StringUtils.hasText(query.getTenantName())) {
            wrapper.like(Tenant::getTenantName, query.getTenantName());
        }
        if (StringUtils.hasText(query.getTenantCode())) {
            wrapper.eq(Tenant::getTenantCode, query.getTenantCode());
        }
        if (StringUtils.hasText(query.getContactPhone())) {
            wrapper.eq(Tenant::getContactPhone, query.getContactPhone());
        }
        if (query.getStatus() != null) {
            wrapper.eq(Tenant::getStatus, query.getStatus());
        }
        if (query.getPackageId() != null) {
            wrapper.eq(Tenant::getPackageId, query.getPackageId());
        }
        if (StringUtils.hasText(query.getProvince())) {
            wrapper.eq(Tenant::getProvince, query.getProvince());
        }
        if (StringUtils.hasText(query.getCity())) {
            wrapper.eq(Tenant::getCity, query.getCity());
        }
        if (query.getExpireTimeStart() != null) {
            wrapper.ge(Tenant::getExpireTime, query.getExpireTimeStart());
        }
        if (query.getExpireTimeEnd() != null) {
            wrapper.le(Tenant::getExpireTime, query.getExpireTimeEnd());
        }
        if (query.getCreateTimeStart() != null) {
            wrapper.ge(Tenant::getCreateTime, query.getCreateTimeStart());
        }
        if (query.getCreateTimeEnd() != null) {
            wrapper.le(Tenant::getCreateTime, query.getCreateTimeEnd());
        }

        wrapper.orderByDesc(Tenant::getCreateTime);
        return wrapper;
    }

    /**
     * 生成唯一租户编码
     */
    private String generateTenantCode() {
        String datePart = LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"));
        String randomPart = String.format("%04d", ThreadLocalRandom.current().nextInt(10000));
        String code = "TEN" + datePart + randomPart;

        // 如果冲突，加随机后缀
        int retry = 0;
        while (!isCodeAvailable(code, null) && retry < 10) {
            randomPart = String.format("%04d", ThreadLocalRandom.current().nextInt(10000));
            code = "TEN" + datePart + randomPart;
            retry++;
        }
        return code;
    }

    /**
     * Tenant → TenantVO 转换
     */
    private TenantVO toVO(Tenant tenant) {
        TenantVO vo = TenantConvert.INSTANCE.toVO(tenant);
        vo.setRegistrationSource(tenant.getRegistrationSource());

        // 填充套餐名称
        if (tenant.getPackageId() != null) {
            Package pkg = packageMapper.selectById(tenant.getPackageId());
            if (pkg != null) {
                vo.setPackageName(pkg.getPackageName());
            }
        }

        var usage = capacity.usage(tenant.getId());
        vo.setStudentCount(usage.students());
        vo.setTeacherCount(usage.teachers());
        vo.setApiCallUsed(usage.calls());
        vo.setStorageUsed(usage.storageMb());

        return vo;
    }
}