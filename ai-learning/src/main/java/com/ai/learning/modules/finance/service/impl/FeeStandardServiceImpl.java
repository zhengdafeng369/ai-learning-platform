package com.ai.learning.modules.finance.service.impl;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.finance.entity.FeeStandard;
import com.ai.learning.modules.finance.mapper.FeeStandardMapper;
import com.ai.learning.modules.finance.service.FeeStandardService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Slf4j
@Service
@RequiredArgsConstructor
public class FeeStandardServiceImpl extends ServiceImpl<FeeStandardMapper, FeeStandard> implements FeeStandardService {

    @Override
    public PageResult<FeeStandard> pageQuery(Integer pageNum, Integer pageSize, String courseName, String priceType) {
        LambdaQueryWrapper<FeeStandard> wrapper = new LambdaQueryWrapper<FeeStandard>()
                .like(StringUtils.hasText(courseName), FeeStandard::getCourseName, courseName)
                .eq(StringUtils.hasText(priceType), FeeStandard::getPriceType, priceType)
                .orderByDesc(FeeStandard::getCreateTime);

        Page<FeeStandard> page = new Page<>(pageNum, pageSize);
        Page<FeeStandard> result = this.page(page, wrapper);

        PageResult<FeeStandard> pageResult = new PageResult<>();
        pageResult.setRecords(result.getRecords());
        pageResult.setTotal(result.getTotal());
        return pageResult;
    }

    @Override
    public boolean updateById(FeeStandard entity) {
        LambdaUpdateWrapper<FeeStandard> wrapper = new LambdaUpdateWrapper<>();
        wrapper.eq(FeeStandard::getId, entity.getId());
        wrapper.set(FeeStandard::getStatus, entity.getStatus());
        wrapper.set(FeeStandard::getCourseType, entity.getCourseType());
        wrapper.set(FeeStandard::getCourseName, entity.getCourseName());
        wrapper.set(FeeStandard::getPriceType, entity.getPriceType());
        wrapper.set(FeeStandard::getPrice, entity.getPrice());
        wrapper.set(FeeStandard::getUnit, entity.getUnit());
        log.info("更新收费标准，id={}, courseType={}, courseName={}, priceType={}, price={}, unit={}, status={}",
                entity.getId(), entity.getCourseType(), entity.getCourseName(), entity.getPriceType(),
                entity.getPrice(), entity.getUnit(), entity.getStatus());
        return this.update(wrapper);
    }
}