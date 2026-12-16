package com.ai.learning.modules.studentParent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 学生-家长绑定关系的入参（不含 id，更新时按主键也需要另传）。
 *
 * <p>relationType 取 1~7（父/母/祖父母/外祖父母/其他监护人），isPrimary 标记主要联系人，
 * bindStatus=0 表示已解绑，解绑时建议同时写 unbindTime 保留历史。
 */
@Data
@Schema(description = "学生与家长关系表DTO")
public class StudentParentDTO {


    /**
     * 学生用户ID
     */
    @Schema(description = "学生用户ID")
    private Long studentId;


    /**
     * 家长用户ID
     */
    @Schema(description = "家长用户ID")
    private Long parentId;


    /**
     * 与学生关系：1、父亲 2、母亲 3、爷爷 4、奶奶 5、外公 6、外婆 7、其他监护人
     */
    @Schema(description = "与学生关系：1、父亲 2、母亲 3、爷爷 4、奶奶 5、外公 6、外婆 7、其他监护人")
    private Byte relationType;


    /**
     *  是否主联系人： 0、否 1、是  
     */
    @Schema(description = " 是否主联系人： 0、否 1、是  ")
    private Byte isPrimary;


    /**
     *  是否紧急联系人： 0、否 1、是  
     */
    @Schema(description = " 是否紧急联系人： 0、否 1、是  ")
    private Byte emergencyContact;


    /**
     * 绑定状态： 0、已解绑 1、正常
     */
    @Schema(description = "绑定状态： 0、已解绑 1、正常")
    private Byte bindStatus;


    /**
     * 绑定时间
     */
    @Schema(description = "绑定时间")
    private LocalDateTime bindTime;


    /**
     * 解绑时间
     */
    @Schema(description = "解绑时间")
    private LocalDateTime unbindTime;


    /**
     * 备注信息
     */
    @Schema(description = "备注信息")
    private String remark;


    /**
     * 创建人ID
     */
    @Schema(description = "创建人ID")
    private Long createBy;


    /**
     * 更新人ID
     */
    @Schema(description = "更新人ID")
    private Long updateBy;


}