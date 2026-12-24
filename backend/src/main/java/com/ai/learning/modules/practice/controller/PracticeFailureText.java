package com.ai.learning.modules.practice.controller;

import com.ai.learning.modules.practice.entity.Practice;

import java.util.Set;

/** 失败原因对外脱敏：只透出可公开的原文案。 */
final class PracticeFailureText {

    private static final Set<String> PUBLIC_FAILURES = Set.of(
            "整卷作答无法可靠判定，请检查原图后补传或重新批改",
            "识别服务拒绝了试卷识别请求，请联系管理员核对识别配置后重试",
            "识别服务授权不可用，请联系管理员恢复服务后重试",
            "识别服务暂时不可用，请稍后重新批改",
            "试卷图片无法读取，请重新上传清晰的 JPG 或 PNG",
            "未能识别出试题，请检查图片清晰度和页序后重试",
            "试卷识别失败，请检查图片后重新批改"
    );

    private PracticeFailureText() {
    }

    /**
     * 把库里的 errorMsg 映射成可对外的提示语。
     *
     * <p>只有 status = 3（批改失败）才返回内容，其余状态统一返回 null；errorMsg 中的堆栈、服务商原文、
     * 账号欠费等内部信息绝不直接外泄，只做「原文案白名单」或按前缀改写。新增失败原因时必须
     * 在此登记，否则用户只会看到笼统提示。</p>
     *
     * @param practice 练习实体，不能为 null
     * @return 可展示的失败原因，或 null（非失败状态）
     */
    static String visible(Practice practice) {
        if (!Byte.valueOf((byte) 3).equals(practice.getStatus())) return null;
        String reason = practice.getErrorMsg();
        // Keep worker stack traces and provider request data out of records returned to users.
        if (reason == null || reason.isBlank()) return "批改未完成。请联系管理员查看失败详情。";
        if (reason.equals("整卷作答无法可靠判定，请检查原图后补传或重新批改")) {
            return "已生成逐题结果，但本次没有可确认的对错结果。请打开详情查看待核题，再决定是否补传或重跑。";
        }
        return PUBLIC_FAILURES.contains(reason) ? reason : "批改未完成。请联系管理员查看失败详情。";
    }
}
