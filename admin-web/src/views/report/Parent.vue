<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { shareReport, type StudyEvidence } from '@/api/exam'
import { practiceSchoolStages, practiceSubjects, type PracticeSchoolStage } from '@/api/practiceSubjects'
import ReportHero from './components/ReportHero.vue'
import ReportPerformanceSection from './components/ReportPerformanceSection.vue'
import ReportTrendSection from './components/ReportTrendSection.vue'
import ReportFocusCards from './components/ReportFocusCards.vue'
import { useParentReport } from './composables/useParentReport'
import { useReportImageExport } from './composables/useReportImageExport'
import {
  accuracy, actionPointOf, actionScriptOf, baselineCellsOf, baselineConclusionOf,
  difficultyRowsOf, difficultySummaryOf, parentTipsOf, prioritiesOf, weakPointsOf,
} from './parentReportFormat'

const router = useRouter()
const subjectLabels: Record<string, string> = practiceSubjects
const {
  studentName, report, loading, failed, studentId, period, periodDate, stage, subject,
  displayPeriod, subjectOptions, sharing, copyShareLink, showAccessCode, followupText, load,
} = useParentReport()

const periodName = computed(() => ({ week: '周', month: '月', quarter: '季度' }[period.value]))
const periodTabs: { value: 'week' | 'month' | 'quarter'; label: string }[] = [
  { value: 'week', label: '周报' },
  { value: 'month', label: '月报' },
  { value: 'quarter', label: '季报' },
]
const displayPeriodName = computed(() => ({ week: '周', month: '月', quarter: '季度' }[displayPeriod.value]))
const stageOptions = Object.entries(practiceSchoolStages) as [PracticeSchoolStage, string][]
const hasResults = computed(() => Boolean(report.value?.current.graded))
const assessed = computed(() => (report.value?.current.graded || 0) + (report.value?.current.blank || 0))
const currentRate = computed(() => accuracy(report.value?.current.correct || 0, assessed.value))
const rateChange = computed(() => {
  const current = assessed.value ? (report.value?.current.correct || 0) / assessed.value : null
  const previousTotal = (report.value?.previous.graded || 0) + (report.value?.previous.blank || 0)
  const previous = previousTotal ? (report.value?.previous.correct || 0) / previousTotal : null
  return current == null || previous == null ? null : Math.round((current - previous) * 100)
})
const causes = computed(() => (report.value?.causes || []).filter(cause => cause.current > 0)
  .sort((a, b) => b.current - a.current).slice(0, 5))
const progress = computed(() => (report.value?.points || []).filter(point =>
  point.currentCount > 0 && point.currentCorrect === point.currentCount &&
  point.historicalCount > point.historicalCorrect).slice(0, 5))
const priorities = computed(() => prioritiesOf(report.value))
const weakPoints = computed(() => weakPointsOf(report.value))
/** 「今晚 15 分钟」行动卡：优先取最靠前的弱项，没有弱项时退回下阶段复习重点。 */
const actionPoint = computed(() => actionPointOf(weakPoints.value, priorities.value))
const actionQuestions = computed(() => (actionPoint.value?.evidence || []).slice(0, 3))
const actionScript = computed(() => actionScriptOf(actionPoint.value, actionQuestions.value))
function openActionQuestion(question: StudyEvidence) {
  void router.push({ name: 'ExamResult', query: {
    practiceId: question.practiceId, questionId: question.questionId, studentId: studentId.value || undefined
  } })
}
const uncertainCount = computed(() => report.value?.current.review || 0)
const reviewInfo = computed(() => {
  const activity = report.value?.reviewActivity
  if (!activity || !activity.attempts) return null
  return { attempts: activity.attempts, variants: activity.variantAttempts || 0 }
})
const difficultySummary = computed(() => difficultySummaryOf(difficultyRowsOf(report.value)))
const parentTips = computed(() => parentTipsOf(weakPoints.value))
const trendWeeks = computed(() => (report.value?.weeklyTrend || []).map(item => {
  const total = (item.graded || 0) + (item.blank || 0)
  const row = subject.value ? (item.subjects || []).find(entry => entry.subject === subject.value) : null
  const subjectTotal = row ? (row.graded || 0) + (row.blank || 0) : 0
  return {
    label: item.from.slice(5),
    overall: total ? Math.round(item.correct / total * 100) : null,
    subject: row && subjectTotal ? Math.round(row.correct / subjectTotal * 100) : null,
  }
}))
/** 页脚标题里的周期说法，和工具栏的「周报 / 月报 / 季报」保持同一套口径。 */
const footerPeriodName = computed(() => ({ week: '周报告', month: '月度报告', quarter: '季度报告' }[displayPeriod.value]))
/** 保存长图：先签发家长链接作为二维码内容，再把报告主体截成 1080 宽的长图下载。 */
const { sheetRef, exporting, saveReportImage: exportImage } = useReportImageExport({
  fileName: () => `报告_${studentName.value || '学生'}_${displayPeriodName.value}.png`,
  title: () => `${studentName.value || '学生'} · ${footerPeriodName.value}`,
  cutoff: () => report.value?.latestAnswerDate || undefined,
  qrText: async () => {
    const { data } = await shareReport({ studentId: studentId.value, week: periodDate.value || undefined,
      period: period.value, subject: subject.value || undefined }, 30)
    return `${location.origin}${data.path}`
  },
})
async function saveReportImage() {
  if (!studentId.value) return
  await exportImage()
}
const positiveChanges = computed(() => {
  const items = [...(report.value?.latest?.improvement || [])]
  progress.value.forEach(point => items.push(`${point.name} 本周答对 ${point.currentCorrect}/${point.currentCount} 题`))
  return [...new Set(items)].slice(0, 4)
})
const statusText = computed(() => {
  if (!hasResults.value) return `本${displayPeriodName.value}还没有足够的批改结果`
  if (rateChange.value != null && rateChange.value >= 5) return `本${displayPeriodName.value}表现有进步，继续保持练习节奏`
  if (rateChange.value != null && rateChange.value <= -5) return `本${displayPeriodName.value}需要重点巩固，建议按计划完成复习`
  return `本${displayPeriodName.value}表现相对稳定，建议继续巩固薄弱环节`
})
const statusTone = computed(() => rateChange.value != null && rateChange.value >= 5 ? 'positive' : 'neutral')
const subjectRows = computed(() => (report.value?.subjectResults || []).filter(row => (row.graded || 0) + (row.blank || 0) > 0).slice(0, 4))
/** 基线对比：本期 / 上期 / 班均 / 目标，班均不可用时单独标注样本不足。 */
const baselineCells = computed(() => baselineCellsOf(report.value?.baseline, displayPeriodName.value))
const baselineConclusion = computed(() => baselineConclusionOf(report.value?.baseline))
const levelName = (tier: string) => ({ 基础: '基础', 进阶: '进阶', 拓展: '拓展' }[tier] || '重点')
const evidenceText = (point: { currentCount: number; currentCorrect: number }) =>
  `${point.currentCorrect}/${point.currentCount} 题，有效样本${point.currentCount < 3 ? '较少，先继续观察' : '充足'}`
const heroEyebrow = computed(() => `LEARNING REPORT · ${periodName.value}报`)
const heroSub = computed(() => {
  const data = report.value
  if (!data) return ''
  return `${data.current.from} — ${data.current.to}　数据截至 ${data.latestAnswerDate || data.current.to}　对比 ${data.previous.from} — ${data.previous.to}`
})

function updatePeriod(nextPeriod: 'week' | 'month' | 'quarter') {
  void router.push({ name: 'ReportParent', query: { studentId: studentId.value, period: nextPeriod, week: periodDate.value || undefined } })
}
function updateStage(nextStage: PracticeSchoolStage | '') {
  void router.push({ name: 'ReportParent', query: { studentId: studentId.value, period: period.value, week: periodDate.value || undefined, stage: nextStage || undefined, subject: undefined } })
}
function updateSubject(nextSubject: string) {
  void router.push({ name: 'ReportParent', query: { studentId: studentId.value, period: period.value, week: periodDate.value || undefined, stage: stage.value || undefined, subject: nextSubject || undefined } })
}
function chooseDate(date?: string | null) {
  void router.push({ name: 'ReportParent', query: { studentId: studentId.value, period: period.value, week: date || undefined } })
}
function backToStudents() {
  const previous = router.options.history.state.back
  if (typeof previous === 'string' && router.resolve(previous).name === 'StudentList') router.back()
  else void router.push({ name: 'StudentList' })
}
function printReport() { window.print() }
</script>

<template>
  <main class="parent-report">
    <div class="report-nav">
      <el-button link @click="backToStudents">← 返回学生列表</el-button>
    </div>

    <div class="report-toolbar no-export">
      <div class="segmented" role="group" aria-label="报告周期">
        <button v-for="tab in periodTabs" :key="tab.value" type="button"
          :class="['seg-item', { active: displayPeriod === tab.value }]"
          @click="updatePeriod(tab.value)">{{ tab.label }}</button>
      </div>
      <div class="toolbar-filters">
        <el-select :model-value="stage" aria-label="学段" placeholder="学段" clearable @update:model-value="updateStage">
          <el-option v-for="item in stageOptions" :key="item[0]" :label="item[1]" :value="item[0]" />
        </el-select>
        <el-select :model-value="subject" aria-label="科目" placeholder="科目" clearable :disabled="!stage" @update:model-value="updateSubject">
          <el-option v-for="item in subjectOptions" :key="item[0]" :label="item[1]" :value="item[0]" />
        </el-select>
        <el-date-picker :model-value="periodDate" type="date" value-format="YYYY-MM-DD"
          :placeholder="'报告日期'" :aria-label="`报告${periodName}`" :disabled-date="(date: Date) => date > new Date()"
          @update:model-value="chooseDate" />
        <el-button v-if="periodDate || period !== 'week'" link class="toolbar-reset" @click="chooseDate()">回到今天</el-button>
      </div>
      <div class="toolbar-actions">
        <el-button v-if="report || loading" :loading="sharing" :disabled="loading" @click="copyShareLink">家长链接</el-button>
        <el-button v-if="report || loading" :disabled="loading" @click="showAccessCode">访问码</el-button>
        <el-button v-if="report || loading" :loading="exporting" :disabled="loading" @click="saveReportImage">保存长图</el-button>
        <el-button v-if="report || loading" type="primary" :disabled="loading" @click="printReport">打印 / PDF</el-button>
      </div>
    </div>

    <div class="report-body" v-loading="loading">
      <el-alert v-if="failed" title="家长报告加载失败" type="error" :closable="false">
        <el-button link @click="load">重新加载</el-button>
      </el-alert>

      <article v-if="report" ref="sheetRef" class="report-sheet">
        <ReportHero :report="report" :eyebrow="heroEyebrow" :title="studentName"
          :subject-label="subject ? subjectLabels[subject] : ''" :sub="heroSub"
          :rate="currentRate" :rate-change="rateChange" />

      <section class="report-section">
        <div class="section-head"><span class="index">01</span><h2>学习结论</h2></div>
        <div class="verdict" :class="statusTone">
          <p class="verdict-main">{{ statusText }}</p>
          <p v-if="hasResults">本{{ periodName }}完成 {{ report.current.papers }} 次练习，共 {{ assessed }} 道题纳入结果分析，题目正确率为 {{ currentRate }}。<template v-if="rateChange != null">较上一{{ periodName }}{{ rateChange >= 0 ? '提升' : '下降' }} {{ Math.abs(rateChange) }} 个百分点。</template></p>
          <p v-else>暂时没有足够的逐题结果，新的练习完成后会自动补充报告。</p>
          <p v-if="hasResults && uncertainCount">其中 {{ uncertainCount }} 道题作答证据不足，暂不纳入能力判断。</p>
          <div class="verdict-hint">
            <strong>家长先看这里</strong>
            <span>优先关注下方的重点问题与复习计划，不要只看单次正确率。</span>
          </div>
        </div>

        <p v-if="followupText" class="followup-bar no-export">
          <span class="followup-bar-dot" aria-hidden="true" />{{ followupText }}
        </p>

        <div v-if="actionPoint" class="action-card">
          <div class="action-head">
            <span class="action-badge">ACTION</span>
            <h3>今晚 15 分钟</h3>
            <p>建议今晚 15 分钟内完成</p>
          </div>
          <div class="action-body">
            <p class="action-point">本次重点知识点 · <b>{{ actionPoint.name }}</b></p>
            <p class="action-script">{{ actionScript }}</p>
            <ol v-if="actionQuestions.length" class="action-list">
              <li v-for="(question, index) in actionQuestions" :key="`${question.practiceId}-${question.questionId}`">
                <button type="button" class="action-question" @click="openActionQuestion(question)">
                  <span class="action-no">{{ String(index + 1).padStart(2, '0') }}</span>
                  <span class="action-title">{{ question.title }}</span>
                  <span class="action-qno">第 {{ question.questionNo }} 题</span>
                </button>
              </li>
            </ol>
            <p class="action-foot">点击题目可直接打开原题与该次作答记录，先让孩子自己讲，再一起对照答案。</p>
          </div>
        </div>
        <div v-else-if="hasResults" class="action-card">
          <div class="action-head">
            <span class="action-badge">ACTION</span>
            <h3>今晚 15 分钟</h3>
            <p>建议今晚 15 分钟内完成</p>
          </div>
          <div class="action-body">
            <p class="action-script">本周期未发现明显薄弱点，可以让孩子挑 1 道拓展题练手，保持手感。</p>
          </div>
        </div>
      </section>

      <ReportPerformanceSection :report="report" :subject-labels="subjectLabels" :subject-rows="subjectRows"
        :baseline-cells="baselineCells" :baseline-conclusion="baselineConclusion"
        :difficulty-summary="difficultySummary" />

      <ReportTrendSection :weeks="trendWeeks" :subject-name="subject ? subjectLabels[subject] : ''" />

      <section class="report-section">
        <div class="section-head"><span class="index">04</span><h2>诊断</h2></div>
        <div class="block" v-if="report.latest">
          <h3>最近一次有逐题结果的试卷</h3>
          <p class="latest-title">{{ report.latest.title }}<span>答对 {{ report.latest.correct }} / {{ report.latest.graded }} 题</span></p>
          <ul v-if="report.latest.improvement.length"><li v-for="item in report.latest.improvement" :key="item">{{ item }}</li></ul>
        </div>
        <div class="block" v-if="hasResults">
          <h3>主要错因</h3>
          <table v-if="causes.length">
            <thead><tr><th>错因</th><th>本{{ periodName }}</th><th>上一{{ periodName }}</th></tr></thead>
            <tbody><tr v-for="cause in causes" :key="cause.name"><td>{{ cause.name }}</td><td><b>{{ cause.current }}</b></td><td>{{ cause.previous }}</td></tr></tbody>
          </table>
          <p v-else class="muted">本{{ periodName }}暂无可统计的错因。</p>
        </div>
        <div class="block" v-if="positiveChanges.length">
          <h3>积极变化</h3>
          <div class="positive-box"><ul><li v-for="item in positiveChanges" :key="item">{{ item }}</li></ul></div>
        </div>
      </section>

      <section class="report-section">
        <div class="section-head"><span class="index">05</span><h2>重点与行动</h2></div>
        <ReportFocusCards v-if="hasResults" :points="weakPoints" :subject-labels="subjectLabels" show-evidence />
        <div class="block" v-if="progress.length">
          <h3>本{{ periodName }}进步</h3>
          <ul><li v-for="point in progress" :key="point.id">{{ point.name }}（{{ subjectLabels[point.subject] || point.subject }}）答对 {{ point.currentCorrect }} / {{ point.currentCount }} 题，建议继续复练巩固。</li></ul>
        </div>
        <div class="block" v-if="hasResults">
          <h3>错题复习</h3>
          <p v-if="reviewInfo">本{{ periodName }}完成 {{ reviewInfo.attempts }} 次错题复习，其中变式练习 {{ reviewInfo.variants }} 次。</p>
          <p v-else class="muted">本{{ periodName }}暂未记录错题复习，建议从上方重点问题中选 1–2 个先复做。</p>
        </div>
        <div class="block" v-if="priorities.length">
          <h3>下阶段复习重点</h3>
          <ul><li v-for="point in priorities.slice(0, 3)" :key="point.id"><strong>{{ levelName(point.tier) }} · {{ point.name }}</strong>。复做相关错题，再独立完成 3 道同类题，并用自己的话说出关键步骤。<small class="block-note">{{ evidenceText(point) }}</small></li></ul>
        </div>
        <div class="block">
          <h3>家长可以这样配合</h3>
          <div class="plan-box">
            <ol><li v-for="tip in parentTips" :key="tip">{{ tip }}</li></ol>
            <p class="muted">软件负责整理作答和跟踪变化，老师负责确认复杂题和调整练习方向。</p>
          </div>
        </div>
      </section>

      <section class="data-note">
        <strong>报告说明</strong>
        <p>报告只使用已完成批改的题目。未作答会计入结果，作答证据不足的题目单独标记，不直接作为孩子能力判断。知识点样本较少时会显示“继续观察”。</p>
      </section>
      </article>
    </div>
  </main>
</template>

<style scoped src="@/styles/report-sheet.css"></style>
