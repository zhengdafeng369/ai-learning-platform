package com.ai.learning.modules.student.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 学生扩展档案 t_student_info，与 t_user 中学生账号一对一（user_id 关联）。
 *
 * <p>年级、地址、入学时间等以本表为准，账号表上的同名字段只是冗余/历史值；
 * 删除账号时本表不会被级联处理，查询时必须带上 deleted=0。
 * tenant_id 用于机构隔离，必须与所属账号的 tenant_id 保持一致。
 */
@Data
@TableName("t_student_info")
public class StudentInfo {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 对应的账号 ID（t_user.id，role=STUDENT） */
    private Long userId;
    /** 年级，取值必须是 12 个「学段+年级」组合值之一 */
    private String grade;
    /** 学生住址（敏感信息，仅管理员可见） */
    private String address;
    /** 入学/建档时间 */
    private LocalDateTime joinTime;
    /** 所属机构，必须与账号的 tenant_id 一致 */
    private Long tenantId;
    @TableLogic
    private Integer deleted;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}