package com.ai.learning.modules.classes.vo;

import com.ai.learning.framework.common.GradeCatalog;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 班级详情视图，列表与详情接口共用。
 *
 * <p>除班级主体字段外还聚合了班主任/任课老师姓名与费用、学生名单及每周上课时段，
 * 并附带若干只读计算属性（年级名、班级类型名、状态名、满员百分比）供前端直接展示。</p>
 *
 * <p>注意：{@code studentPercent} 以 {@code maxStudentCount} 为分母，上限为空或 0 时
 * 返回 0，前端不应据此判断「未满」。</p>
 */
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

    /** 班级学生精简项，ID 以字符串返回以规避前端精度丢失。 */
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
        // 班级年级已与学生年级统一为「学段+年级」组合值；这里保留对旧编码的兼容转换。
        String grade = GradeCatalog.normalize(gradeCode);
        return grade == null ? "" : grade;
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