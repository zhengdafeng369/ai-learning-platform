package com.ai.learning.modules.finance.service;

import com.ai.learning.framework.response.PageResult;
import com.ai.learning.modules.finance.entity.FeeStandard;
import com.baomidou.mybatisplus.extension.service.IService;

public interface FeeStandardService extends IService<FeeStandard> {
    PageResult<FeeStandard> pageQuery(Integer pageNum, Integer pageSize, String courseName, String priceType);
}