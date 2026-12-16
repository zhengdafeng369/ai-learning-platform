package com.ai.learning.modules.classes.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 新建/更新班级的聚合提交对象，一次提交同时携带班级主体、成员与排课规则。
 *
 * <p>与 {@link ClassDTO} 的区别：本对象面向写操作，包含班主任/助教费用、
 * 学生名单与每周上课时段；{@code weekDays} 非空时服务端会据 {@code startDate}
 * 至 {@code endDate} 批量生成排课，因此这些日期格式必须为 yyyy-MM-dd。</p>
 *
 * <p>{@code id} 非空表示修改已有班级，此时会比对成员差异并做增量同步；
 * 为空表示新建。学生与教师 ID 以字符串传入，避免前端大整数精度丢失。</p>
 */
@Data
public class ClassCreateDTO {
    private Long id;
    private String className;
    private String gradeCode;
    private Integer classType;
    private Integer maxStudentCount;
    private String classroom;
    private String description;
    private String headTeacherId;
    private BigDecimal headTeacherClassFee;
    private String assistantTeacherId;
    private BigDecimal assistantTeacherHourlyRate;
    private List<String> studentIds;
    private String startDate;
    private String endDate;
    private List<WeekDayTime> weekDays;

    /** 单个每周上课时段，星期取值 1 至 7，时间格式 HH:mm。 */
    @Data
    public static class WeekDayTime {
        private Integer weekDay;
        private String startTime;
        private String endTime;
    }
}