<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import type { StudyEvidence } from '@/api/exam'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import WeeklyKnowledgePanel from './components/WeeklyKnowledgePanel.vue'
import WeeklyComplexityPanel from './components/WeeklyComplexityPanel.vue'
import WeeklyMasteryPanel from './components/WeeklyMasteryPanel.vue'
import WeeklyTrendPanel from './components/WeeklyTrendPanel.vue'
import WeeklyHistoryPanel from './components/WeeklyHistoryPanel.vue'
import WeeklyOverviewPanel from './components/WeeklyOverviewPanel.vue'
import WeeklyEvidencePanel from './components/WeeklyEvidencePanel.vue'
import WeeklyAnalysisPanel from './components/WeeklyAnalysisPanel.vue'
import WeeklyPlanPanel from './components/WeeklyPlanPanel.vue'
import WeeklyTierPanel from './components/WeeklyTierPanel.vue'
import WeeklyEvidenceDialog from './components/WeeklyEvidenceDialog.vue'
import { useWeeklyStudy } from './composables/useWeeklyStudy'
import { hasAnswers, subjectLabel, today } from './weeklyReportFormat'

const router = useRouter()
function backToStudents() {
  const previous = router.options.history.state.back
  if (typeof previous === 'string' && router.resolve(previous).name === 'StudentList') router.back()
  else void router.push({ name: 'StudentList' })
}

const evidenceDialog = ref<InstanceType<typeof WeeklyEvidenceDialog>>()
const {
  canGeneratePlan, studentProfile, managed, studentsLoading, studentId, studentName,
  subject, week, report, plan, loading, failed, planLoading, planFailed, showAll, historyId,
  period, periodName, subjectOptions, fallbackToHistory, canAdvance, movePeriod, refresh, generatePlan
} = useWeeklyStudy(() => evidenceDialog.value?.close())

function viewQuestion(question: StudyEvidence) {
  void router.push({ name: 'ExamResult', query: {
    practiceId: question.practiceId, questionId: question.questionId, studentId: studentId.value || undefined
  } })
}
function openEvidence(title: string, entries: StudyEvidence[]) {
  evidenceDialog.value?.open(title, entries)
}

/**
 * 打印当前报告。浏览器打印对话框里选「存储为 PDF」即得到 PDF 文件，
 * 打印样式由 weekly-profile.scss 的 @media print 负责：隐藏导航、筛选器与按钮，只保留报告正文。
 */
function printReport() {
  window.print()
}
</script>

<template>
  <section class="profile weekly-profile-root" :class="{ 'role-workspace': studentProfile }"
           v-loading="loading && !report">
    <WorkspacePageHeader v-if="studentProfile" title="我的学情报告"
      description="按学科和统计周期查看练习表现、常见错因与需要巩固的知识点。" />
    <header class="profile-header">
      <h2 v-if="!studentProfile">{{ managed ? '学生侧写' : '我的学情报告' }}</h2>
      <div class="filters">
        <el-button v-if="managed" @click="backToStudents">返回学生列表</el-button>
        <el-tag v-if="managed && studentName" type="info">{{ studentName }}</el-tag>
        <el-select v-model="subject" aria-label="学科" placeholder="全部学科">
          <el-option label="全部学科" value="" />
          <el-option v-for="item in subjectOptions" :key="item" :label="subjectLabel(item)" :value="item" />
        </el-select>
        <el-select v-model="period" aria-label="统计周期" @change="refresh(true)">
          <el-option label="按周" value="week" />
          <el-option label="按月" value="month" />
          <el-option label="按季度" value="quarter" />
        </el-select>
        <el-button :disabled="!report" @click="movePeriod(-1)">上{{ periodName }}</el-button>
        <el-date-picker v-model="week" type="date" value-format="YYYY-MM-DD" placeholder="选择统计日期"
                        :disabled-date="(date: Date) => date > new Date()" aria-label="统计日期" />
        <el-button :disabled="!canAdvance" @click="movePeriod(1)">下{{ periodName }}</el-button>
        <el-button v-if="fallbackToHistory || (week && week !== today())" text @click="week = today()">回到本期</el-button>
        <el-button :disabled="loading || (managed && !studentId)" @click="refresh()">刷新</el-button>
        <el-button v-if="report" @click="printReport">打印 / 导出 PDF</el-button>
      </div>
    </header>

    <el-alert v-if="failed" title="学情报告加载失败" type="error" :closable="false">
      <el-button link type="primary" @click="refresh()">重试</el-button>
    </el-alert>
    <el-empty v-else-if="managed && !studentId && !studentsLoading" description="请选择可查看的学生" />
    <template v-if="report">
      <!-- 仅打印时出现：补上被隐藏的筛选器里包含的学生、周期与学科信息。 -->
      <div class="print-meta">
        <h1>{{ managed ? `${studentName || ''} 学生侧写`.trim() : '我的学情报告' }}</h1>
        <p>{{ periodName }}统计：{{ report.current.from }} 至 {{ report.current.to }} · {{ subject ? subjectLabel(subject) : '全部学科' }}</p>
      </div>
      <p v-if="fallbackToHistory" class="muted">
        本期暂无逐题作答，正在显示最近有记录的周期（{{ report.current.from }} 至 {{ report.current.to }}）。
      </p>
      <p v-else-if="!hasAnswers(report.current)" class="muted">
        {{ subject ? subjectLabel(subject) + '在所选周期没有逐题作答记录。' : '所选周期没有逐题作答记录。' }}
        <el-button v-if="report.latestAnswerDate" link type="primary"
          @click="week = report.latestAnswerDate ?? ''">查看最近有记录的周期</el-button>
      </p>
      <WeeklyKnowledgePanel :report="report" :subject="subject"
                            @update:subject="subject = $event" @open-evidence="openEvidence" />
      <WeeklyComplexityPanel :report="report" />
      <WeeklyMasteryPanel :report="report" @open-evidence="openEvidence" />
      <WeeklyTrendPanel :report="report" :period="period" @view-question="viewQuestion" />
      <WeeklyHistoryPanel :report="report" :subject="subject" :history-id="historyId"
                          @update:historyId="historyId = $event" @view-question="viewQuestion" />
      <WeeklyOverviewPanel :report="report" @open-evidence="openEvidence" />
      <WeeklyEvidencePanel :report="report" @open-evidence="openEvidence" />
      <WeeklyAnalysisPanel :report="report" @open-evidence="openEvidence" />
      <WeeklyPlanPanel v-if="period === 'week'" :plan="plan" :plan-loading="planLoading"
                       :plan-failed="planFailed" :can-generate-plan="canGeneratePlan"
                       @generate="generatePlan" @open-evidence="openEvidence" />
      <WeeklyTierPanel :report="report" :show-all="showAll"
                       @update:showAll="showAll = $event" @open-evidence="openEvidence" />
    </template>

    <WeeklyEvidenceDialog ref="evidenceDialog" :managed="managed" :student-id="studentId" />
  </section>
</template>

<style lang="scss">
@use './weekly-profile.scss';
</style>

<style scoped>
.profile { display: grid; gap: 16px; padding: 18px; }
.profile.role-workspace { padding: 0; gap: 18px; }
.role-workspace .profile-header { background: #fff; border: 1px solid #e0e8e1; border-radius: 14px; padding: 14px 18px; }
.role-workspace .filters .el-button + .el-button { margin-left: 0; }
.profile-header, .filters { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.profile-header { justify-content: space-between; }
.profile-header h2 { margin: 0; }
.filters .el-select { width: 145px; }
.muted { color: var(--el-text-color-secondary); }
</style>
