package com.ai.learning.modules.practice.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("t_practice_image")
public class PracticeImage {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long practiceId;
    private Integer imageType;    // 1-试卷页，2-答题卡
    private String filePath;      // 存储路径（相对路径）
    private String fileName;      // 原始文件名
    private Long fileSize;        // 文件大小（字节）
    private Integer sortOrder;    // 排序
    private LocalDateTime createTime;
}