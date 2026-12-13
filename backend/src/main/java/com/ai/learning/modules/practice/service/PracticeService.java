package com.ai.learning.modules.practice.service;

import com.ai.learning.modules.examResult.vo.ExamResultVO;
import com.ai.learning.modules.practice.entity.Practice;
import com.ai.learning.modules.practice.entity.PracticeImage;
import com.baomidou.mybatisplus.extension.service.IService;

import javax.validation.constraints.NotBlank;
import java.util.List;

/**
 * 用户练习表，存储用户上传的试卷和答题卡信息 Service
 *
 * @author ph
 * @since 2026-05-19
 */
public interface PracticeService extends IService<Practice> {

//    void startMarking(Long practiceId, String studentCode);

    ExamResultVO getResultDetail(Long practiceId);

    String getQuestionCropPath(Long practiceId, Long questionId);

    String getQuestionFigurePath(Long practiceId, Long questionId, int index);

    /**
     * 创建练习并保存图片信息到 t_practice_image
     * @param userId 用户ID
     * @param title 练习标题
     * @param subject 学科
     * @param studentCode 学生代码
     * @param paperImages 试卷图片列表（不含 practiceId, sortOrder, createTime）
     * @param answerImages 答题卡图片列表（不含 practiceId, sortOrder, createTime）
     * @return 练习ID
     */
    Long createPracticeWithImages(Long userId, @NotBlank(message = "练习标题不能为空") String title,
                                  @NotBlank(message = "学科不能为空") String subject,
                                  @NotBlank(message = "学生代码不能为空") String studentCode,
                                  List<PracticeImage> paperImages,
                                  List<PracticeImage> answerImages);

    /**
     * 删除练习及关联图片（级联删除）
     * @param practiceId 练习ID
     */
    void deletePracticeWithImages(Long practiceId);
}