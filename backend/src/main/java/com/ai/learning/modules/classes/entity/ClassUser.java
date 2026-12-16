package com.ai.learning.modules.classes.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 班级成员关系实体，对应 t_class_user，一个用户在一个班级一条记录。
 *
 * <p>{@code roleType} 区分学生与教师（STUDENT/TEACHER），排课与课时统计只认
 * {@code roleType = 'STUDENT'} 且 {@code status = 1} 的成员；{@code status}
 * 为成员是否在读，退班时置为失效并记录 {@code leaveTime}，不物理删除，
 * 以便历史上课记录仍能关联。</p>
 */
@Data
@TableName("t_class_user")
public class ClassUser {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long classId;
    private Long userId;
    private String userType;
    private String roleType;
    private Integer status;
    private LocalDateTime joinTime;
    private LocalDateTime leaveTime;
    private Long tenantId;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}