<script setup lang="ts">
import { computed, onActivated, onDeactivated, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  createReportCode, shareReport, teacherReportFollowup, weeklyStudy,
  type ReportFollowupState, type StudyEvidence, type WeeklyStudy,
} from '@/api/exam'
import StudyRadar from '@/components/StudyRadar.vue'
import StudyTrend from '@/components/StudyTrend.vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { studentDetail } from '@/api/student'
import { exportReportImage } from '@/utils/exportReportImage'
import { practiceSchoolStages, practiceSchoolStage, practiceSubjects, practiceSubjectsForStage, type PracticeSchoolStage } from '@/api/practiceSubjects'

const route = useRoute()
const router = useRouter()
const subjectLabels: Record<string, string> = practiceSubjects
const studentName = ref('')
const report = ref<WeeklyStudy>()
const loading = ref(false)
const failed = ref(false)
let active = false
let revision = 0

const studentId = computed(() => typeof route.query.studentId === 'string' ? route.query.studentId : '')
const period = computed<'week' | 'month' | 'quarter'>(() => route.query.period === 'month' || route.query.period === 'quarter' ? route.query.period : 'week')
const periodName = computed(() => ({ week: '周', month: '月', quarter: '季度' }[period.value]))
const periodTabs: { value: 'week' | 'month' | 'quarter'; label: string }[] = [
  { value: 'week', label: '周报' },
  { value: 'month', label: '月报' },
  { value: 'quarter', label: '季报' },
]
const periodDate = computed(() => typeof route.query.week === 'string' ? route.query.week : '')
const stage = computed<PracticeSchoolStage | ''>(() => {
  const value = typeof route.query.stage === 'string' ? route.query.stage : ''
  return Object.prototype.hasOwnProperty.call(practiceSchoolStages, value) ? value as PracticeSchoolStage : ''
})
const subject = computed(() => typeof route.query.subject === 'string' ? route.query.subject : '')
const resolvedPeriod = ref<'week' | 'month' | 'quarter'>('week')
const displayPeriod = computed(() => resolvedPeriod.value || period.value)
const displayPeriodName = computed(() => ({ week: '周', month: '月', quarter: '季度' }[displayPeriod.value]))
const stageOptions = Object.entries(practiceSchoolStages) as [PracticeSchoolStage, string][]
const subjectOptions = computed(() => practiceSubjectsForStage(stage.value)
  .filter(([code]) => !report.value?.subjects?.length || report.value.subjects.includes(code))
  .sort((a, b) => {
    const priority = (label: string) => label.includes('数学') ? 0 : label.includes('英语') ? 1 : 2
    return priority(a[1]) - priority(b[1]) || a[1].localeCompare(b[1], 'zh-CN')
  }))
const accuracy = (correct: number, total: number) => total ? `${Math.round(correct / total * 100)}%` : '—'
const rateTone = (correct: number, total: number) => {
  if (!total) return 'low'
  const rate = correct / total * 100
  return rate >= 80 ? 'good' : rate >= 60 ? 'mid' : 'low'
}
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
const priorities = computed(() => (report.value?.points || []).filter(point => point.currentCount > point.currentCorrect)
  .sort((a, b) => {
    const tier = (name: string) => ({ 基础: 0, 进阶: 1, 拓展: 2 }[name] ?? 3)
    return tier(a.tier) - tier(b.tier) || (b.currentCount - b.currentCorrect) - (a.currentCount - a.currentCorrect)
  }).slice(0, 5))
const weakPoints = computed(() => (report.value?.masteryPoints || []).filter(point =>
  point.status === '未掌握' || point.status === '待巩固' || point.status === '遗忘'
).sort((a, b) => (a.rate - b.rate) || (b.sampleCount - a.sampleCount)).slice(0, 3))
/** 「今晚 15 分钟」行动卡：优先取最靠前的弱项，没有弱项时退回下阶段复习重点。 */
const actionPoint = computed(() => {
  const weak = weakPoints.value[0]
  if (weak) return { key: weak.id, name: weak.name, cause: weak.lastCause, evidence: weak.evidence || [] }
  const priority = priorities.value[0]
  if (priority) return { key: priority.id, name: priority.name, cause: '', evidence: priority.evidence || [] }
  return null
})
const actionQuestions = computed(() => (actionPoint.value?.evidence || []).slice(0, 3))
const actionScript = computed(() => {
  const point = actionPoint.value
  if (!point) return ''
  const cause = point.cause ? `重点看「${point.cause}」这类问题，` : ''
  const practice = actionQuestions.value.length
    ? `再独立做下面 ${actionQuestions.value.length} 道题。`
    : '再独立做 2 道同类题。'
  return `让孩子用自己的话说一遍「${point.name}」的解题步骤，${cause}${practice}`
})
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
const difficultyRows = computed(() => (report.value?.difficultyResults || [])
  .filter(row => row.level >= 1 && row.level <= 3 && (row.graded || 0) + (row.blank || 0) > 0)
  .map(row => {
    const total = (row.graded || 0) + (row.blank || 0)
    const label = ({ 1: '简单题', 2: '中等题', 3: '困难题' } as Record<number, string>)[row.level]
    return { level: row.level, label, correct: row.correct, total, rate: accuracy(row.correct, total) }
  }))
const difficultySummary = computed(() => {
  const rateOf = (level: number) => {
    const row = difficultyRows.value.find(item => item.level === level)
    return row ? row.correct / row.total : null
  }
  const easy = rateOf(1)
  const hard = rateOf(3)
  if (easy == null) return ''
  if (easy < 0.6) return '基础题仍需巩固，建议先回归课本例题。'
  if (hard == null) return '基础题掌握较稳，可继续巩固中等题。'
  return hard < 0.5 ? '基础题掌握较稳，主要失分在难题。' : '各难度表现均衡，可尝试提升题目复杂度。'
})
/** 学科分层：后端只对白名单科目下发 levelProfile，缺失时整块不渲染。 */
const levelNames: Record<string, string> = { weak: '基础薄弱', middle: '中等', advanced: '进阶', unknown: '样本不足' }
const confidenceNames: Record<string, string> = { high: '高', medium: '中', low: '低' }
const levelProfile = computed(() => {
  const data = report.value?.levelProfile
  if (!data) return null
  const curveOf = (level: number) => {
    const row = (data.difficultyCurve || []).find(item => item.level === level)
    const rate = row ? Number(row.rate) : Number.NaN
    const known = Number.isFinite(rate)
    return { text: known ? `${Math.round(rate)}%` : '—', width: known ? `${Math.round(rate)}%` : '0%',
      tone: !known ? 'low' : rate >= 80 ? 'good' : rate >= 60 ? 'mid' : 'low',
      count: row ? `${row.correct}/${row.graded} 题` : '' }
  }
  const thresholds = data.thresholds
  const stability = data.stability
  const sample = data.sample
  const detail = [
    stability ? `稳定度：${stability.stable} 个知识点稳定 · ${stability.unstable} 个不稳定 · ${stability.insufficient} 个样本不足` : '',
    sample ? `样本量：${sample.graded} 题有效作答` : '',
  ].filter(Boolean).join('　')
  const basis = '按简单题与中档题正确率分档，样本不足时不下结论'
  return {
    name: levelNames[data.level] || '样本不足',
    confidence: confidenceNames[data.confidence] || '低',
    easy: curveOf(1),
    middle: curveOf(2),
    detail,
    note: thresholds
      ? `${basis}；本学科判定线：简单题正确率低于 ${thresholds.weakRateBelow}% 记为基础薄弱，中档题正确率不低于 ${thresholds.advancedRateAtLeast}% 记为进阶。`
      : `${basis}。`,
  }
})
const parentTips = computed(() => {
  const tips = ['先让孩子说出错在哪里，再查看标准答案，不直接代替完成。']
  weakPoints.value.slice(0, 2).forEach(point => {
    tips.push(`围绕「${point.name}」，本周陪孩子复做 2 道同类题，并让孩子口述关键步骤。`)
  })
  if (tips.length < 3) tips.push('每次复习后记录是否能独立完成关键步骤。')
  return tips
})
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
const radarAxes = computed(() => subjectRows.value
  .map(row => ({ name: subjectLabels[row.subject] || row.subject,
    rate: Math.round(row.correct / (row.graded + row.blank) * 100) }))
  .filter(axis => Number.isFinite(axis.rate)))
const sharing = ref(false)
async function copyShareLink() {
  if (!studentId.value) return
  sharing.value = true
  try {
    const { data } = await shareReport({ studentId: studentId.value, week: periodDate.value || undefined,
      period: period.value, subject: subject.value || undefined }, 30)
    const link = `${location.origin}${data.path}`
    try { await navigator.clipboard.writeText(link) } catch { /* 浏览器不支持剪贴板时仅在提示中展示 */ }
    ElMessage.success(`已生成 ${data.expireDays} 天有效链接：${link}`)
  } catch {
    ElMessage.error('生成分享链接失败，请稍后重试')
  } finally { sharing.value = false }
}
async function showAccessCode() {
  if (!studentId.value) return
  try {
    const { data } = await createReportCode({ studentId: studentId.value, period: period.value,
      subject: subject.value || undefined })
    await ElMessageBox.alert(
      `访问码：${data.code}\n家长打开 ${location.origin}/report/access 输入此码即可查看本${period.value === 'month' ? '月' : period.value === 'quarter' ? '季度' : '周'}报告。`,
      '家长访问码', { confirmButtonText: '知道了' })
  } catch {
    ElMessage.error('生成访问码失败，请稍后重试')
  }
}
const sheetRef = ref<HTMLElement>()
const exporting = ref(false)
/** 页脚标题里的周期说法，和工具栏的「周报 / 月报 / 季报」保持同一套口径。 */
const footerPeriodName = computed(() => ({ week: '周报告', month: '月度报告', quarter: '季度报告' }[displayPeriod.value]))
function nowText() {
  const now = new Date()
  const two = (value: number) => String(value).padStart(2, '0')
  return `${now.getFullYear()}-${two(now.getMonth() + 1)}-${two(now.getDate())} ${two(now.getHours())}:${two(now.getMinutes())}`
}
/** 保存长图：先签发家长链接作为二维码内容，再把报告主体截成 1080 宽的长图下载。 */
async function saveReportImage() {
  const target = sheetRef.value
  if (!studentId.value || !target || exporting.value) return
  exporting.value = true
  try {
    const { data } = await shareReport({ studentId: studentId.value, week: periodDate.value || undefined,
      period: period.value, subject: subject.value || undefined }, 30)
    const cutoff = report.value?.latestAnswerDate
    const generatedAt = nowText()
    await exportReportImage({
      target,
      fileName: `报告_${studentName.value || '学生'}_${displayPeriodName.value}.png`,
      footer: {
        title: `${studentName.value || '学生'} · ${footerPeriodName.value}`,
        subtitle: cutoff ? `生成时间 ${generatedAt} · 数据截至 ${cutoff}` : `生成时间 ${generatedAt}`,
        qrText: `${location.origin}${data.path}`,
        hint: '扫码查看完整报告',
      },
    })
  } catch {
    ElMessage.error('长图生成失败，可改用打印 / PDF')
  } finally { exporting.value = false }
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
const baseline = computed(() => report.value?.baseline)
const baselineCells = computed(() => {
  const data = baseline.value
  if (!data) return []
  const percent = (value: number | null) => value == null ? '—' : `${value}%`
  return [
    { key: 'current', label: '本期', value: percent(data.currentRate), note: `本${displayPeriodName.value}` },
    { key: 'previous', label: '上期', value: percent(data.previousRate), note: `上一${displayPeriodName.value}` },
    { key: 'class', label: '班均', value: data.hasClassData ? percent(data.classRate) : '—',
      note: data.hasClassData ? `${data.classSize ?? '—'} 人参与` : '样本不足' },
    { key: 'target', label: '目标', value: percent(data.targetRate), note: '阶段目标' },
  ]
})
const baselineConclusion = computed(() => {
  const data = baseline.value
  if (!data || data.currentRate == null) return ''
  const target = data.targetRate == null ? ''
    : data.targetRate <= data.currentRate ? '已达到阶段目标' : `距目标还差 ${data.targetRate - data.currentRate}pt`
  if (!data.hasClassData || data.classRate == null) return target
  const gap = data.currentRate - data.classRate
  if (gap > 0) return target ? `高于班均 ${gap}pt，${target}` : `高于班均 ${gap}pt`
  if (gap < 0) return `低于班均 ${-gap}pt，建议先看下方重点问题`
  return target ? `与班均持平，${target}` : '与班均持平'
})
const levelName = (tier: string) => ({ 基础: '基础', 进阶: '进阶', 拓展: '拓展' }[tier] || '重点')
const evidenceText = (point: { currentCount: number; currentCorrect: number }) =>
  `${point.currentCorrect}/${point.currentCount} 题，有效样本${point.currentCount < 3 ? '较少，先继续观察' : '充足'}`

/** 家长回执横条：已读时间取 MM-DD HH:mm，取数失败时整条不渲染。 */
const followup = ref<ReportFollowupState | null>(null)
const followupResultNames: Record<string, string> = { done: '已完成', partial: '部分完成', none: '未完成' }
let followupRevision = 0
const followupText = computed(() => {
  const state = followup.value
  if (!state) return ''
  const parts = [state.viewedAt ? `家长已读 ${state.viewedAt.slice(5, 16)}` : '家长尚未查看']
  if (state.action?.text) parts.push(`约定：${state.action.text}`)
  if (state.review?.result) parts.push(`回顾：${followupResultNames[state.review.result] || '已记录'}`)
  return parts.join(' · ')
})

async function loadFollowup() {
  const request = ++followupRevision
  followup.value = null
  if (!active || route.name !== 'ReportParent' || !studentId.value) return
  try {
    const { data } = await teacherReportFollowup({ studentId: studentId.value, period: period.value,
      week: periodDate.value || undefined, subject: subject.value || undefined })
    if (request !== followupRevision) return
    followup.value = data
  } catch { /* 回执取数失败时隐藏横条，不影响报告主体 */ }
}

async function load() {
  if (!active || route.name !== 'ReportParent' || !studentId.value) return
  void loadFollowup()
  const request = ++revision
  studentName.value = ''
  report.value = undefined
  failed.value = false
  loading.value = true
  try {
    const [student, study] = await Promise.all([
      studentDetail(studentId.value),
      weeklyStudy({ studentId: studentId.value, week: periodDate.value || undefined, period: period.value, subject: subject.value || undefined })
    ])
    if (request !== revision) return
    studentName.value = student.data.userName
    report.value = study.data
    resolvedPeriod.value = period.value
    if (!study.data.current.graded && !study.data.current.papersWithResults && !subject.value && period.value === 'week') {
      for (const broader of ['month', 'quarter'] as const) {
        const expanded = await weeklyStudy({ studentId: studentId.value, week: periodDate.value || undefined, period: broader })
        if (expanded.data.current.graded || expanded.data.current.papersWithResults) { report.value = expanded.data; resolvedPeriod.value = broader; break }
      }
    }
  } catch { if (request === revision) failed.value = true }
  finally { if (request === revision) loading.value = false }
}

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

watch([studentId, period, periodDate, subject, stage], load)
onActivated(() => { active = true; void load() })
onDeactivated(() => { active = false; revision++; followupRevision++ })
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
      <header class="report-hero">
        <div class="hero-copy">
          <span class="hero-eyebrow">LEARNING REPORT · {{ periodName }}报</span>
          <h1>{{ studentName }}<span v-if="subject" class="hero-subject"> · {{ subjectLabels[subject] }}</span></h1>
          <p class="hero-sub">{{ report.current.from }} — {{ report.current.to }}　数据截至 {{ report.latestAnswerDate || report.current.to }}　对比 {{ report.previous.from }} — {{ report.previous.to }}</p>
        </div>
        <div class="hero-score">
          <b>{{ currentRate }}</b>
          <span>有效题正确率</span>
          <em v-if="rateChange != null" :class="rateChange >= 0 ? 'up' : 'down'">{{ rateChange >= 0 ? '▲' : '▼' }} {{ Math.abs(rateChange) }} pt</em>
        </div>
        <div class="hero-strip">
          <div><b>{{ report.current.papers }}</b><span>批改记录</span></div>
          <div><b>{{ report.current.papersWithResults }}</b><span>含逐题结果</span></div>
          <div><b>{{ assessed }}</b><span>纳入分析题数</span></div>
          <div><b>{{ report.current.graded }}</b><span>已批改题数</span></div>
        </div>
      </header>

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

      <section class="report-section">
        <div class="section-head"><span class="index">02</span><h2>学习表现</h2></div>
        <div class="block baseline-block" v-if="baseline">
          <h3>基线对比</h3>
          <div class="baseline-grid">
            <div v-for="cell in baselineCells" :key="cell.key" :class="['baseline-cell', { 'is-empty': cell.value === '—' }]">
              <span class="baseline-label">{{ cell.label }}</span>
              <b class="baseline-value">{{ cell.value }}</b>
              <small class="baseline-note">{{ cell.note }}</small>
            </div>
          </div>
          <p v-if="baselineConclusion" class="baseline-verdict">{{ baselineConclusion }}</p>
        </div>
        <div class="block" v-if="subjectRows.length">
          <h3>各学科正确率</h3>
          <div class="bar-list">
            <div v-for="row in subjectRows" :key="row.subject" class="bar-row">
              <span class="bar-name">{{ subjectLabels[row.subject] || row.subject }}</span>
              <div class="bar-track"><i :class="rateTone(row.correct, row.graded + row.blank)" :style="{ width: accuracy(row.correct, row.graded + row.blank) }" /></div>
              <b class="bar-value">{{ accuracy(row.correct, row.graded + row.blank) }}</b>
              <small class="bar-count">{{ row.correct }}/{{ row.graded + row.blank }}</small>
            </div>
          </div>
        </div>
        <div class="block" v-if="radarAxes.length >= 3">
          <h3>学科掌握雷达</h3>
          <StudyRadar :axes="radarAxes" />
        </div>
        <div class="block" v-if="difficultyRows.length">
          <h3>题目难度结构</h3>
          <p v-if="difficultySummary" class="dimension-note">{{ difficultySummary }}</p>
          <div class="bar-list">
            <div v-for="row in difficultyRows" :key="row.level" class="bar-row">
              <span class="bar-name">{{ row.label }}</span>
              <div class="bar-track"><i :class="rateTone(row.correct, row.total)" :style="{ width: row.rate }" /></div>
              <b class="bar-value">{{ row.rate }}</b>
              <small class="bar-count">{{ row.correct }}/{{ row.total }}</small>
            </div>
          </div>
        </div>
        <div class="block level-profile" v-if="levelProfile">
          <h3>学科分层</h3>
          <p class="dimension-note">当前分层为<span class="tag">{{ levelProfile.name }}</span>，判定置信度{{ levelProfile.confidence }}。</p>
          <div class="bar-list">
            <div class="bar-row">
              <span class="bar-name">简单题</span>
              <div class="bar-track"><i :class="levelProfile.easy.tone" :style="{ width: levelProfile.easy.width }" /></div>
              <b class="bar-value">{{ levelProfile.easy.text }}</b>
              <small class="bar-count">{{ levelProfile.easy.count }}</small>
            </div>
            <div class="bar-row">
              <span class="bar-name">中档题</span>
              <div class="bar-track"><i :class="levelProfile.middle.tone" :style="{ width: levelProfile.middle.width }" /></div>
              <b class="bar-value">{{ levelProfile.middle.text }}</b>
              <small class="bar-count">{{ levelProfile.middle.count }}</small>
            </div>
          </div>
          <p v-if="levelProfile.detail" class="dimension-note">{{ levelProfile.detail }}</p>
          <p class="block-note">{{ levelProfile.note }}</p>
        </div>
      </section>

      <section v-if="trendWeeks.some(week => week.overall != null)" class="report-section">
        <div class="section-head"><span class="index">03</span><h2>近 8 周正确率趋势</h2></div>
        <StudyTrend :weeks="trendWeeks" :subject-name="subject ? subjectLabels[subject] : ''" />
      </section>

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
        <div class="block" v-if="hasResults && weakPoints.length">
          <h3>当前最需要关注的三个问题</h3>
          <div class="focus-grid">
            <article v-for="(point, index) in weakPoints" :key="point.id" class="focus-card">
              <div class="focus-top">
                <span class="focus-rank">{{ String(index + 1).padStart(2, '0') }}</span>
                <span class="tag">{{ point.status }}</span>
                <strong>{{ point.name }}</strong>
                <small>{{ subjectLabels[point.subject] || point.subject }}</small>
              </div>
              <div class="focus-rate">
                <b>{{ point.rate }}%</b>
                <span>{{ point.recentCorrect }}/{{ point.recentCount }} 题</span>
                <div class="bar-track"><i :class="rateTone(point.recentCorrect, point.recentCount)" :style="{ width: point.rate + '%' }" /></div>
              </div>
              <p>主要表现为{{ point.lastCause || '需要继续观察' }}。</p>
              <p class="evidence">{{ point.sampleCount < 3 ? '样本较少，暂不下定论。' : '已有多次作答证据，可作为本阶段重点。' }} <span v-if="point.evidence.length">可查看 {{ point.evidence.length }} 道相关题。</span></p>
            </article>
          </div>
        </div>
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
