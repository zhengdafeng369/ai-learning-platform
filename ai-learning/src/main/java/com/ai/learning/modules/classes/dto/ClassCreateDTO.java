package com.ai.learning.modules.classes.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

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

    @Data
    public static class WeekDayTime {
        private Integer weekDay;
        private String startTime;
        private String endTime;
    }
}