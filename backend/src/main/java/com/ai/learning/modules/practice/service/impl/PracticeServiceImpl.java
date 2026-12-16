package com.ai.learning.modules.practice.service.impl;

import com.ai.learning.modules.examResult.vo.ExamResultVO;
import com.ai.learning.modules.knowledgePoint.entity.KnowledgePoint;
import com.ai.learning.modules.knowledgePoint.mapper.KnowledgePointMapper;
import com.ai.learning.modules.practice.entity.Practice;
import com.ai.learning.modules.practice.entity.PracticeImage;
import com.ai.learning.modules.practice.mapper.PracticeImageMapper;
import com.ai.learning.modules.practice.mapper.PracticeMapper;
import com.ai.learning.modules.practice.service.PracticeService;
import com.ai.learning.modules.practice.service.GradingFields;
import com.ai.learning.modules.question.entity.Question;
import com.ai.learning.modules.question.mapper.QuestionMapper;
import com.ai.learning.modules.question.vo.QuestionVO;
import com.ai.learning.modules.studentAnswer.entity.StudentAnswer;
import com.ai.learning.modules.studentAnswer.mapper.StudentAnswerMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.ai.learning.framework.util.FileStorageService;
import com.ai.learning.framework.util.TextEncoding;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * <p>
 * 用户练习表，存储用户上传的试卷和答题卡信息 服务实现类
 * </p>
 *
 * <p>实现要点：练习与题目按 exam_activity_id = practice.id 关联；本类负责练习主表与图片明细的落库、
 * 删除时的物理文件清理（提交后异步删，避免误删未提交数据），以及把题目 + 作答拼装成 ExamResultVO。
 * 权限校验不在这里做，调用方需先用 PracticeAccess 判权。</p>
 *
 * @author ph
 * @since 2026-05-19
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PracticeServiceImpl extends ServiceImpl<PracticeMapper, Practice> implements PracticeService {

    private final StudentAnswerMapper studentAnswerMapper;
    private final QuestionMapper questionMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final PracticeImageMapper practiceImageMapper;
    private final GradingFields gradingFields;
    private final FileStorageService fileStorage;


    // ========================== 新方法：创建练习并保存图片详情 ==========================
    /**
     * 创建练习主表记录，并把试卷图与答题卡图作为明细批量落库。
     * <p>
     * 副作用：事务内写库插入 t_practice 一行与若干 t_practice_image 明细（图片按传入顺序统一编号排序）；
     * 练习状态初始为 0（待处理），图片路径只存在明细表，主表不再冗余路径字段。
     * 不校验权限，调用方需先用 PracticeAccess 判权，并在同一事务内登记批改占位。
     *
     * @param userId      上传者用户 ID
     * @param title       练习标题
     * @param subject     学科编码
     * @param studentCode 学生编码（用于作答关联）
     * @param paperImages 试卷图片明细，可为 null
     * @param answerImages 答题卡图片明细，可为 null
     * @return 新建练习的 ID
     */
    @Override
    @Transactional
    public Long createPracticeWithImages(Long userId, String title, String subject,
                                         String studentCode,
                                         List<PracticeImage> paperImages,
                                         List<PracticeImage> answerImages) {
        log.info("[练习创建] 开始创建练习，用户ID: {}, 标题: {}, 学生代码: {}", userId, title, studentCode);

        // 1. 插入练习主表（不再存储图片路径）
        Practice practice = new Practice();
        practice.setUserId(userId);
        practice.setTitle(title);
        practice.setSubject(subject);
        practice.setStudentCode(studentCode);
        practice.setStatus((byte) 0); // 待处理
        // 注意：不设置 paperFilePaths 和 answerFilePaths，表中这两个字段应允许为空或已废弃
        this.save(practice);

        Long practiceId = practice.getId();
        log.info("[练习创建] 练习主表插入成功，ID: {}", practiceId);

        // 2. 合并图片列表，填充公共字段
        List<PracticeImage> allImages = new ArrayList<>();
        int sort = 1;

        // 处理试卷图片（imageType=1）
        if (paperImages != null) {
            for (PracticeImage img : paperImages) {
                img.setPracticeId(practiceId);
                img.setSortOrder(sort++);
                img.setCreateTime(LocalDateTime.now());
                allImages.add(img);
            }
        }
        // 处理答题卡图片（imageType=2）
        if (answerImages != null) {
            for (PracticeImage img : answerImages) {
                img.setPracticeId(practiceId);
                img.setSortOrder(sort++);
                img.setCreateTime(LocalDateTime.now());
                allImages.add(img);
            }
        }

        // 3. 批量插入图片
        if (!allImages.isEmpty()) {
            // 使用循环插入（适合图片数量少的场景）
            for (PracticeImage img : allImages) {
                practiceImageMapper.insert(img);
            }
            log.info("[练习创建] 成功插入 {} 张图片记录", allImages.size());
        } else {
            log.warn("[练习创建] 没有图片需要插入，练习ID: {}", practiceId);
        }

        log.info("[练习创建] 创建成功，练习ID: {}", practiceId);
        log.info("[练习受理] practiceId={}, userId={}, status={}, 试卷图={}, 答题卡图={}", practiceId, userId,
                practice.getStatus(), paperImages == null ? 0 : paperImages.size(),
                answerImages == null ? 0 : answerImages.size());
        return practiceId;
    }


    // ========================== 获取批改结果详情 ==========================
    /**
     * 取批改结果详情。
     *
     * <p>返回条件：练习处于已完成（2）、失败（3）、处理中（1），或存在待确认的识别反馈；
     * 否则返回 null（尚未开始时前端应展示上传状态）。处理中也返回已产出的部分结果以便展示进度。
     *
     * <p>统计口径：总分优先用库里的 total_score，缺失且各题都有分值时才按题累加；
     * 正确率 = 判对题数 / 已判定题数（correct/wrong/blank 或历史 is_correct 非空），
     * 未判定的题不计入分母，分母为 0 时返回 null 而不是 0。题干类文本统一做乱码修复。</p>
     *
     * @return 结果视图，练习不存在或尚未开始批改时返回 null
     */
    @Override
    public ExamResultVO getResultDetail(Long practiceId) {
        Practice practice = getById(practiceId);
        if (practice == null) {
            return null;
        }
        boolean finished = Byte.valueOf((byte) 2).equals(practice.getStatus())
                || Byte.valueOf((byte) 3).equals(practice.getStatus());
        // 处理中（status=1）也返回结果，让前端能显示进度
        boolean processing = Byte.valueOf((byte) 1).equals(practice.getStatus());
        if (!finished && !processing && !questionMapper.hasPendingRecognitionFeedback(practiceId)) {
            return null;
        }

        List<StudentAnswer> answers = studentAnswerMapper.selectForPractice(practiceId, practice.getStudentCode());
        List<Question> questions = questionMapper.selectForPractice(practiceId);

        ExamResultVO vo = new ExamResultVO();
        vo.setId(practiceId);
        vo.setSubject(practice.getSubject());
        vo.setExamActivityId(practiceId);
        vo.setStudentCode(practice.getStudentCode());
        vo.setSubmitTime(practice.getFinishTime());
        vo.setStudentScore(null);
        vo.setFailedPages(practice.getFailedPages());
        vo.setTotalScore(practice.getTotalScore());
        vo.setProcessedPages(practice.getProcessedPages());
        vo.setTotalPages(practice.getTotalPages());
        vo.setStatus(practice.getStatus() != null ? practice.getStatus().intValue() : null);
        if (practice.getTotalScore() == null && practice.getFailedPages() == null && !questions.isEmpty()
                && questions.stream().allMatch(question -> question.getScore() != null)) {
            vo.setTotalScore(questions.stream().map(Question::getScore)
                    .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add));
        }
        var questionsById = new java.util.HashMap<Long, Question>();
        for (Question question : questions) questionsById.put(question.getId(), question);
        long correct = 0;
        long judged = 0;
        for (StudentAnswer answer : answers) {
            if (!questionsById.containsKey(answer.getQuestionId())) continue;
            String grade = answer.getGradeStatus();
            if ("correct".equals(grade) || "wrong".equals(grade) || "blank".equals(grade)
                    || (grade == null && answer.getIsCorrect() != null)) {
                judged++;
                if ("correct".equals(grade) || (grade == null && Boolean.TRUE.equals(answer.getIsCorrect()))) correct++;
            }
        }
        vo.setCorrectRate(judged == 0 ? null : java.math.BigDecimal.valueOf(correct * 100L)
                .divide(java.math.BigDecimal.valueOf(judged), 2, java.math.RoundingMode.HALF_UP));

        List<QuestionVO> details = new ArrayList<>();
        // 先把 answers 按 questionId 建索引，方便遍历时关联
        var answersByQuestionId = new java.util.HashMap<Long, StudentAnswer>();
        for (StudentAnswer ans : answers) {
            answersByQuestionId.put(ans.getQuestionId(), ans);
        }
        // 遍历所有题目（而不是只有有作答的题）
        for (Question q : questions) {
            StudentAnswer ans = answersByQuestionId.get(q.getId());
            QuestionVO detail = new QuestionVO();
            detail.setQuestionId(q.getId().toString());
            detail.setFigureCount(gradingFields.steps(q.getFigurePaths()).size());
            detail.setQuestionNo(q.getQuestionNo());
            if (q.getCropPath() != null && !q.getCropPath().isBlank()) {
                detail.setCropQuestionId(q.getId().toString());
            }
            detail.setContent(TextEncoding.repairMojibake(q.getContent()));
            detail.setType(q.getType());
            if (q.getType() != null) {
                detail.setTypeName(switch (q.getType()) {
                    case 1 -> "单选题";
                    case 2 -> "多选题";
                    case 3 -> "判断题";
                    case 4 -> "填空题";
                    case 5 -> "问答题";
                    default -> null;
                });
            }
            detail.setCorrectAnswer(TextEncoding.repairMojibake(q.getAnswer()));
            detail.setStudentAnswer(ans != null ? TextEncoding.repairMojibake(ans.getStudentAnswer()) : null);
            detail.setIsCorrect(ans != null ? ans.getIsCorrect() : null);
            detail.setGradeStatus(ans != null ? ans.getGradeStatus() : "ungraded");
            detail.setFeedback(ans != null ? TextEncoding.repairMojibake(ans.getFeedback()) : null);
            detail.setKnowledgePoints(ans != null ? gradingFields.points(ans.getKnowledgePoints()) : new java.util.ArrayList<>());
            var referenceSteps = gradingFields.steps(q.getReferenceSolutionJson());
            detail.setSolutionSteps(referenceSteps.isEmpty() && ans != null
                    ? gradingFields.steps(ans.getSolutionSteps()) : referenceSteps);
            detail.setScore(q.getScore());
            detail.setObtainScore(null);
            detail.setKnowledgePoint(getKnowledgePointName(q.getKnowledgePointId()));
            detail.setDifficulty(q.getDifficulty());
            detail.setCognitiveComplexity(q.getCognitiveComplexity());
            detail.setErrorType(ans != null && ans.getErrorType() != null ? ans.getErrorType().toString() : "");
            detail.setErrorReason(ans != null ? TextEncoding.repairMojibake(ans.getErrorReason()) : null);
            details.add(detail);
        }
        details.sort(java.util.Comparator.comparing(QuestionVO::getQuestionNo));
        vo.setQuestions(details);
        return vo;
    }

    /**
     * 查询某道题在原卷上的切图路径，供题目详情展示。
     * <p>
     * 只读，不写库；不校验权限。
     *
     * @param practiceId 练习 ID
     * @param questionId 题目 ID
     * @return 切图路径；未生成切图时返回 null
     */
    @Override
    public String getQuestionCropPath(Long practiceId, Long questionId) {
        return questionMapper.selectPracticeCrop(practiceId, questionId);
    }

    /**
     * 按序号取某道题的题图（几何图形）路径。
     * <p>
     * 只读，不写库；不校验权限。题图路径以 JSON 形式存在题目上，这里解析后按下标取值。
     *
     * @param practiceId 练习 ID
     * @param questionId 题目 ID
     * @param index      题图序号，从 0 开始
     * @return 题图路径；序号越界或该题没有题图时返回 null
     */
    @Override
    public String getQuestionFigurePath(Long practiceId, Long questionId, int index) {
        var paths = gradingFields.steps(questionMapper.selectPracticeFigures(practiceId, questionId));
        return index >= 0 && index < paths.size() ? paths.get(index) : null;
    }

    // ========================== 删除练习（级联删除图片及物理文件） ==========================
    /**
     * 删除练习与图片记录，并在事务提交后删除磁盘文件。
     *
     * <p>注意：物理删除文件放在 afterCommit 中执行，事务回滚时不会误删；文件删除失败只记 warn，
     * 不会让业务失败（可能残留孤儿文件）。仅删除图片与练习主表，题目/作答等派生数据由
     * PracticeOperations.delete 负责，单独调用本方法会留下孤儿数据。</p>
     */
    @Override
    @Transactional
    public void deletePracticeWithImages(Long practiceId) {
        log.info("[练习删除] 开始删除练习及关联图片，练习ID: {}", practiceId);

        // 1. 查询关联图片（用于删除物理文件）
        List<PracticeImage> images = practiceImageMapper.selectList(
                new LambdaQueryWrapper<PracticeImage>()
                        .eq(PracticeImage::getPracticeId, practiceId)
        );

        // 2. 删除数据库中的图片记录
        practiceImageMapper.delete(
                new LambdaQueryWrapper<PracticeImage>()
                        .eq(PracticeImage::getPracticeId, practiceId)
        );

        this.removeById(practiceId);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                for (PracticeImage img : images) {
                    try {
                        fileStorage.deleteStoredFile(img.getFilePath());
                    } catch (Exception e) {
                        log.warn("删除练习 {} 的原图失败", practiceId, e);
                    }
                }
            }
        });
    }

    // ========================== 辅助方法 ==========================
    private String getKnowledgePointName(Long kpId) {
        if (kpId == null) return "";
        KnowledgePoint kp = knowledgePointMapper.selectById(kpId);
        return kp != null ? kp.getName() : "";
    }
}
