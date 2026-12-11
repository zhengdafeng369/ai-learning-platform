package com.ai.learning.modules.classes.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Data
@Schema(description = "班级信息")
public class ClassVO {

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;
    private String className;
    private String classCode;
    private String gradeCode;
    private String gradeName;
    private Byte classType;
    private String classTypeName;
    private Integer maxStudentCount;
    private Integer currentStudentCount;
    private Integer studentPercent;
    private String classroom;
    private String description;
    private Byte status;
    private String statusDesc;

    // 班主任
    @JsonSerialize(using = ToStringSerializer.class)
    private Long headTeacherId;
    private String headTeacherName;
    private BigDecimal headTeacherClassFee;

    // 任课老师
    @JsonSerialize(using = ToStringSerializer.class)
    private Long assistantTeacherId;
    private String assistantTeacherName;
    private BigDecimal assistantTeacherHourlyRate;

    // 学生
    @JsonSerialize(contentUsing = ToStringSerializer.class)
    private List<Long> studentIds;
    private List<StudentOption> students;
    private String studentNames;

    // 上课时间
    private List<WeekDayTime> weekDays;

    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate startDate;

    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate endDate;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime updateTime;

    public record StudentOption(String id, String name) {}

    // ========== 内部类 ==========

    @Data
    public static class WeekDayTime {
        private Integer weekDay;
        private String startTime;
        private String endTime;
    }

    // ========== 计算属性 ==========

    public String getGradeName() {
        if (gradeCode == null) return "";
        return switch (gradeCode) {
            case "G1" -> "一年级"; case "G2" -> "二年级"; case "G3" -> "三年级";
            case "G4" -> "四年级"; case "G5" -> "五年级"; case "G6" -> "六年级";
            case "C1" -> "初一"; case "C2" -> "初二"; case "C3" -> "初三";
            case "H1" -> "高一"; case "H2" -> "高二"; case "H3" -> "高三";
            default -> gradeCode;
        };
    }

    public String getClassTypeName() {
        if (classType == null) return "";
        return switch (classType) {
            case 1 -> "普通班"; case 2 -> "VIP班"; case 3 -> "一对一";
            case 4 -> "直播班"; case 5 -> "AI训练班";
            default -> "未知";
        };
    }

    public String getStatusDesc() {
        if (status == null) return "未知";
        return switch (status) {
            case 0 -> "已停用"; case 1 -> "正常"; case 2 -> "已结课";
            default -> "未知";
        };
    }

    public Integer getStudentPercent() {
        if (maxStudentCount == null || maxStudentCount == 0) return 0;
        return (int) Math.round((double) currentStudentCount / maxStudentCount * 100);
    }
}