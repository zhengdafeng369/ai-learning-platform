package com.ai.learning.modules.practice.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 练习原始图片明细：一行对应上传的一张试卷页或答题卡页，按 practiceId + sortOrder 组织顺序。
 *
 * <p>只记录文件落到磁盘/对象存储后的相对路径与元信息，不含 OCR 结果；
 * 识别与切片产物在题目表与 outputs/crops 中，删除练习时本表记录需一并清理。
 */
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