<script setup lang="ts">
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import { Refresh } from '@element-plus/icons-vue'
import QuestionText from '@/components/QuestionText.vue'
import QuestionFigures from '@/components/QuestionFigures.vue'
import MathText from '@/components/MathText.vue'
import { STAGE_LABELS, formatTime, nextStageLabel, stateLabel, stateTagType } from './mistakeReview'
import { entryName, subjectLabel, useStudyPlan } from './useStudyPlan'
import StudyPlanList from './StudyPlanList.vue'

const {
  tab, day, limit, busy, failed, offline, truncated, migration, canPractice,
  stats, rowByQuestion, weekText, monthEndDate, monthlyEntries, monthlyDone,
  todayPlan, todayDone, upcoming, mastered, examRecords, examSubjects, examPoints, checklist,
  rangeSubject, rangePoints, load, reviewing, reviewOpen, result, saving, answer, submitted,
  original, originalFigureCount, shownExercise, actionHint, openReview, submit, submitVariant,
  buildChecklist, originalLink
} = useStudyPlan()
</script>

<template>
  <section v-loading="busy" class="role-workspace study-plan">
    <WorkspacePageHeader title="学习计划"
      description="根据错题安排复习，按每天的时间预算逐步巩固。复习结果会同步到账号。">
      <el-button :icon="Refresh" @click="load">刷新计划</el-button>
    </WorkspacePageHeader>
    <el-alert v-if="failed" :title="offline ? '计划加载失败，当前显示上次的离线缓存' : '复习计划加载失败，请刷新重试'"
      type="error" :closable="false" />
    <el-alert v-if="truncated" title="错题较多，学习计划仅基于最近 1000 题生成" type="info" :closable="false" />
    <el-alert v-if="migration" :title="migration" type="success" :closable="true" @close="migration = ''" />
    <el-tabs v-model="tab">
      <el-tab-pane name="plan" label="今日与未来 7 天">
        <StudyPlanList v-model:limit="limit" :week-text="weekText" :day="day" :busy="busy"
          :can-practice="canPractice" :today-plan="todayPlan" :today-done="todayDone" :upcoming="upcoming"
          :monthly-entries="monthlyEntries" :monthly-done="monthlyDone" :month-end-date="monthEndDate"
          :stats="stats" @open-review="openReview" />
      </el-tab-pane>
      <el-tab-pane name="mastered" :label="`已掌握（${mastered.length}）`">
        <el-empty v-if="!mastered.length"
          description="错题在不同日期独立答对两次、且对应知识点连续答对三次后自动进入已修正，会显示在这里" />
        <el-collapse v-else>
          <el-collapse-item v-for="topic in mastered" :key="topic.key" :name="topic.key" :title="topic.name">
            <div v-for="item in topic.items" :key="`${item.practiceId}:${item.questionId}`" class="study-row">
              <div class="row-main">
                <span>{{ item.title }} · 第 {{ item.questionNo }} 题</span>
                <p>{{ subjectLabel(item.subject) }} · 最近复习 {{ formatTime(item.lastReviewAt) }}
                  <span v-if="item.relapseCount"> · 已复发 {{ item.relapseCount }} 次</span></p>
              </div>
              <div class="row-tags">
                <el-tag size="small" :type="stateTagType(item.state)">{{ stateLabel(item.state) }}</el-tag>
                <router-link :to="{ name: 'ExamResult', query: { practiceId: item.practiceId, questionId: item.questionId } }">查看原题</router-link>
              </div>
            </div>
          </el-collapse-item>
        </el-collapse>
      </el-tab-pane>
      <el-tab-pane name="exam" label="考前复习清单">
        <el-space wrap>
          <el-select v-model="rangeSubject" clearable placeholder="全部学科" aria-label="考试学科" style="width:150px" @change="rangePoints = []">
            <el-option v-for="subject in examSubjects" :key="subject" :value="subject" :label="subjectLabel(subject)" />
          </el-select>
          <el-select v-model="rangePoints" multiple filterable collapse-tags placeholder="选择知识点（默认全部）" aria-label="考试知识点" style="width:245px; max-width:100%">
            <el-option v-for="point in examPoints" :key="point" :value="point" :label="point" />
          </el-select>
          <el-button type="primary" :disabled="!examRecords.length" @click="buildChecklist">生成复习清单</el-button>
        </el-space>
        <el-empty v-if="!examRecords.length" description="暂无期末重点，按周计划推进即可" />
        <template v-else-if="checklist">
          <p class="summary">共 {{ checklist.length }} 条重点，未修正优先、复发次数降序。</p>
          <el-empty v-if="!checklist.length" description="所选范围内暂无重点题" />
          <div v-for="item in checklist" :key="item.mistakeId" class="study-row">
            <div class="row-main">
              <strong>{{ item.knowledgePointName || `第 ${item.questionNo || '—'} 题` }}</strong>
              <p>{{ subjectLabel(item.subject) }} · 第 {{ item.questionNo || '—' }} 题 · 复发 {{ item.relapseCount }} 次 ·
                首次答错 {{ formatTime(item.firstWrongTime) }}</p>
            </div>
            <div class="row-tags">
              <el-tag :type="stateTagType(item.state)">
                {{ item.state === 'fixed' || item.state === 'dormant' ? `${stateLabel(item.state)} · 抽查` : stateLabel(item.state) }}
              </el-tag>
              <router-link v-if="rowByQuestion.has(item.questionId)" :to="originalLink(item)">查看原题</router-link>
            </div>
          </div>
        </template>
      </el-tab-pane>
    </el-tabs>
    <el-dialog v-model="reviewOpen" width="min(720px, 95vw)"
      :title="reviewing ? `${entryName(reviewing)} · ${STAGE_LABELS[reviewing.stage]}` : '复习'">
      <template v-if="reviewing">
        <el-alert type="info" :closable="false" :title="actionHint" />
        <template v-if="shownExercise">
          <p class="summary">同类题练习</p>
          <QuestionText :content="shownExercise.stem" />
          <el-form @submit.prevent="submitVariant">
            <el-form-item label="独立作答">
              <el-input v-model="answer" :disabled="Boolean(result)" placeholder="输入整数答案" />
            </el-form-item>
            <el-button v-if="!result" type="primary" native-type="submit"
              :disabled="saving || !/^[-+−＋－]?[０-９0-9]+$/.test(answer.trim())">提交答案</el-button>
          </el-form>
          <p v-if="result" class="summary">{{ submitted ? '答对了' : '答错了' }}，参考答案 {{ shownExercise.answer }}。</p>
        </template>
        <template v-else>
          <QuestionText :content="original?.content || '暂无题干文本'" />
          <QuestionFigures v-if="original && (originalFigureCount || original.hasCrop)"
            :practice-id="original.practiceId" :question-id="original.questionId"
            :count="originalFigureCount" :has-crop="original.hasCrop" />
          <template v-if="result">
            <el-divider />
            <p>参考答案 <MathText :text="original?.standardAnswer || '—'" /></p>
            <ol v-if="original?.solutionSteps?.length" class="standard-solution">
              <li v-for="(step, index) in original.solutionSteps" :key="index"><MathText :text="step" /></li>
            </ol>
          </template>
          <el-space v-else wrap class="review-actions">
            <el-button type="primary" :loading="saving" @click="submit('smooth')">顺畅</el-button>
            <el-button :disabled="saving" @click="submit('stuck')">卡住</el-button>
            <el-button :disabled="saving" @click="submit('wrong')">答错</el-button>
          </el-space>
        </template>
        <p v-if="result" class="summary">已记录为「{{ stateLabel(result.state) }}」，下一次复习：{{ nextStageLabel(result.nextStage) }}。
          <template v-if="result.repeated">同一天同一阶段已提交过，本次未重复记录，也未重复推进状态。</template>
        </p>
      </template>
      <template #footer><el-button @click="reviewOpen = false">返回计划</el-button></template>
    </el-dialog>
  </section>
</template>

<style scoped>
.study-plan :deep(.el-tabs__header) { margin-bottom: 20px; }
.study-plan :deep(.el-tabs__item) { height: 46px; font-weight: 600; }
.study-plan :deep(.el-tab-pane:not(:first-child)) {
  border: 1px solid #e0e8e1; border-radius: 14px; background: #fff; padding: clamp(12px, 2vw, 22px);
}
.study-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px 16px; padding: 12px 0; border-top: 1px solid var(--el-border-color-lighter); overflow-wrap: anywhere; }
.study-row p, .summary { margin: 5px 0 0; color: var(--el-text-color-secondary); line-height: 1.6; font-size: 13px; }
.row-main { min-width: 0; }
.row-tags { display: inline-flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.standard-solution { color: #185750; background: #edf8f7; padding: 8px 12px 8px 34px; margin: 0; }
.review-actions { margin-top: 14px; }
@media (max-width: 600px) { .study-plan :deep(.el-tabs__item) { padding-inline: 9px; } }
</style>
