package com.ai.learning.modules.practice.controller;

import com.ai.learning.modules.practice.entity.Practice;

import java.util.Set;

/** 失败原因对外脱敏：只透出可公开的原文案。 */
final class PracticeFailureText {

    private static final Set<String> PUBLIC_FAILURES = Set.of(
            "整卷作答无法可靠判定，请检查原图后补传或重新批改",
            "DeepSeek 和千问网页版均未能完成作答补读，所有题目待核。请查看详情。",
            "千问兜底被百炼拒绝（Arrearage）。请恢复百炼账户的 API 服务后重跑；已保存的批改结果会保留。",
            "阿里云 OCR 服务已过期，百炼视觉兜底也因账号欠费受限。请联系管理员恢复服务后，用原图重新批改。",
            "阿里云识别服务因账号欠费受限，请联系管理员恢复服务后重新批改",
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
        if (reason.startsWith("千问网页版浏览器未连接")
                || reason.startsWith("千问网页版没有可用的浏览器会话")
                || reason.startsWith("千问网页版自动化依赖未安装")) {
            return "千问网页版兜底无法连接浏览器。请联系管理员恢复千问浏览器连接后，使用原图重新批改。";
        }
        if (reason.startsWith("千问网页拒绝访问")) {
            return "千问网页版拒绝了兜底请求。请联系管理员检查登录状态后重试。";
        }
        if (reason.equals("备用作答识别服务不可用，所有题目待核。请查看详情，并联系管理员恢复识别服务。")) {
            return "DeepSeek 和千问网页版均未能完成作答补读，所有题目待核。请查看详情。";
        }
        if (reason.contains("OcrServiceExpired")) {
            return "试卷识别服务授权已到期。请联系管理员恢复服务后，使用原图重新批改。";
        }
        if (reason.startsWith("千问网页版未返回可核验 JSON") || reason.startsWith("千问网页版失败环节：读取")) {
            return "千问网页版兜底未返回可用题干。可先查看原图，再尝试重新批改。";
        }
        if (reason.equals("整卷作答无法可靠判定，请检查原图后补传或重新批改")) {
            return "已生成逐题结果，但本次没有可确认的对错结果。请打开详情查看待核题，再决定是否补传或重跑。";
        }
        return PUBLIC_FAILURES.contains(reason) ? reason : "批改未完成。请联系管理员查看失败详情。";
    }
}
