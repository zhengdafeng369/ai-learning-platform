<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import {
  reportByCode, reportFollowup, reportFollowupHistory, sharedReport,
  type FollowupResultCode, type ReportFollowupHistory, type ReportFollowupState, type WeeklyStudy,
} from '@/api/exam'
import { practiceSubjects } from '@/api/practiceSubjects'
import StudyRadar from '@/components/StudyRadar.vue'
import StudyTrend from '@/components/StudyTrend.vue'
import { ElMessage } from 'element-plus'
import { exportReportImage } from '@/utils/exportReportImage'

const route = useRoute()
const subjectLabels: Record<string, string> = practiceSubjects
const studentName = ref('')
const period = ref('week')
const report = ref<WeeklyStudy>()
const loading = ref(true)
const failed = ref('')

const token = computed(() => typeof route.query.token === 'string' ? route.query.token : '')
const code = computed(() => typeof route.query.code === 'string' ? route.query.code : '')
const pdfUrl = computed(() => code.value
  ? `/api/public/report/code/${code.value}/pdf`
  : `/api/public/report/${token.value}/pdf`)
const periodLabel = computed(() => ({ week: '周报', month: '月报', quarter: '季度报告' }[period.value] || '周报'))
const periodShort = computed(() => ({ week: '周', month: '月', quarter: '季度' }[period.value] || '周'))
const accuracy = (correct: number, total: number) => total ? `${Math.round(correct / total * 100)}%` : '—'
const rateTone = (correct: number, total: number) => {
  if (!total) return 'low'
  const rate = correct / total * 100
  return rate >= 80 ? 'good' : rate >= 60 ? 'mid' : 'low'
}
const hasResults = computed(() => Boolean(report.value?.current?.graded))
const assessed = computed(() => (report.value?.current.graded || 0) + (report.value?.current.blank || 0))
const currentRate = computed(() => accuracy(report.value?.current.correct || 0, assessed.value))
const subjectRows = computed(() => (report.value?.subjectResults || [])
  .filter(row => (row.graded || 0) + (row.blank || 0) > 0))
const radarAxes = computed(() => subjectRows.value
  .map(row => ({ name: subjectLabels[row.subject] || row.subject,
    rate: Math.round(row.correct / (row.graded + row.blank) * 100) }))
  .filter(axis => Number.isFinite(axis.rate)))
const difficultyRows = computed(() => (report.value?.difficultyResults || [])
  .filter(row => row.level >= 1 && row.level <= 3 && (row.graded || 0) + (row.blank || 0) > 0)
  .map(row => ({ level: row.level, label: ({ 1: '简单题', 2: '中等题', 3: '困难题' } as Record<number, string>)[row.level],
    correct: row.correct, total: (row.graded || 0) + (row.blank || 0),
    rate: accuracy(row.correct, (row.graded || 0) + (row.blank || 0)) })))
const trendWeeks = computed(() => (report.value?.weeklyTrend || []).map(item => {
  const total = (item.graded || 0) + (item.blank || 0)
  return { label: item.from.slice(5), overall: total ? Math.round(item.correct / total * 100) : null, subject: null }
}))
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
const causes = computed(() => (report.value?.causes || []).filter(cause => cause.current > 0)
  .sort((a, b) => b.current - a.current).slice(0, 5))
/** 基线对比：与教师端同一块内容，班均不可用时标注样本不足。 */
const baseline = computed(() => report.value?.baseline)
const baselineCells = computed(() => {
  const data = baseline.value
  if (!data) return []
  const percent = (value: number | null) => value == null ? '—' : `${value}%`
  return [
    { key: 'current', label: '本期', value: percent(data.currentRate), note: `本${periodShort.value}` },
    { key: 'previous', label: '上期', value: percent(data.previousRate), note: `上一${periodShort.value}` },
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
const weakPoints = computed(() => (report.value?.masteryPoints || []).filter(point =>
  point.status === '未掌握' || point.status === '待巩固' || point.status === '遗忘'
).sort((a, b) => (a.rate - b.rate) || (b.sampleCount - a.sampleCount)).slice(0, 3))
const tips = computed(() => {
  const items = ['先让孩子说出错在哪里，再查看标准答案，不直接代替完成。']
  weakPoints.value.slice(0, 2).forEach(point => {
    items.push(`围绕「${point.name}」，本周陪孩子复做 2 道同类题，并让孩子口述关键步骤。`)
  })
  if (items.length < 3) items.push('每次复习后记录是否能独立完成关键步骤。')
  return items
})
const priorities = computed(() => (report.value?.points || []).filter(point => point.currentCount > point.currentCorrect)
  .sort((a, b) => {
    const tier = (name: string) => ({ 基础: 0, 进阶: 1, 拓展: 2 }[name] ?? 3)
    return tier(a.tier) - tier(b.tier) || (b.currentCount - b.currentCorrect) - (a.currentCount - a.currentCorrect)
  }).slice(0, 5))
/** 「今晚 15 分钟」行动卡：分享页无登录态，题目只作为文字列表展示。 */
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
const statusText = computed(() => {
  if (!hasResults.value) return `本${periodLabel.value.replace('报', '')}还没有足够的批改结果`
  const current = assessed.value ? (report.value?.current.correct || 0) / assessed.value : 0
  const previousTotal = (report.value?.previous.graded || 0) + (report.value?.previous.blank || 0)
  const previous = previousTotal ? (report.value?.previous.correct || 0) / previousTotal : null
  if (previous == null) return '本次报告已生成，可先关注下方重点问题。'
  const change = Math.round((current - previous) * 100)
  if (change >= 5) return '本期表现有进步，继续保持练习节奏。'
  if (change <= -5) return '本期需要重点巩固，建议按计划完成复习。'
  return '本期表现相对稳定，建议继续巩固薄弱环节。'
})
function printReport() { window.print() }

const sheetRef = ref<HTMLElement>()
const exporting = ref(false)
function nowText() {
  const now = new Date()
  const two = (value: number) => String(value).padStart(2, '0')
  return `${now.getFullYear()}-${two(now.getMonth() + 1)}-${two(now.getDate())} ${two(now.getHours())}:${two(now.getMinutes())}`
}
/** 保存长图：分享页没有教师态，二维码直接用当前地址，保持 code / token 不变。 */
async function saveReportImage() {
  const target = sheetRef.value
  if (!target || exporting.value) return
  exporting.value = true
  try {
    const cutoff = report.value?.latestAnswerDate
    const generatedAt = nowText()
    await exportReportImage({
      target,
      fileName: `报告_${studentName.value || '学生'}_${periodShort.value}.png`,
      footer: {
        title: `${studentName.value || '学生'} · ${periodLabel.value}`,
        subtitle: cutoff ? `生成时间 ${generatedAt} · 数据截至 ${cutoff}` : `生成时间 ${generatedAt}`,
        qrText: location.href,
        hint: '扫码查看完整报告',
      },
    })
  } catch {
    ElMessage.error('长图生成失败，可改用打印 / PDF')
  } finally { exporting.value = false }
}

/* ---------- 家长回执：已读、本周约定、周末回顾与历史 ---------- */
/** 回执凭据：访问码优先，其次分享链接 token。 */
const followupKind = computed<'code' | 'token'>(() => code.value ? 'code' : 'token')
const followupCredential = computed(() => code.value || token.value)
const followupState = ref<ReportFollowupState>()
const draftLimit = 200
const draft = ref('')
const actionSubmitting = ref(false)
const actionNotice = ref('')
const actionError = ref('')
const reviewChoices: { value: FollowupResultCode; label: string }[] = [
  { value: 'done', label: '完成' },
  { value: 'partial', label: '部分完成' },
  { value: 'none', label: '未完成' },
]
const reviewResult = ref<FollowupResultCode | ''>('')
const reviewText = ref('')
const reviewSubmitting = ref(false)
const reviewNotice = ref('')
const reviewError = ref('')
const historyOpen = ref(false)
const historyLoading = ref(false)
const historyError = ref('')
const history = ref<ReportFollowupHistory>()
const resultLabels: Record<string, string> = { done: '已完成', partial: '部分完成', none: '未完成' }
const resultLabel = (value?: string | null) => (value && resultLabels[value]) || '未回顾'
const resultTone = (value?: string | null) =>
  value === 'done' || value === 'partial' || value === 'none' ? value : 'none'
/** 预置约定文案：优先取最靠前的弱项知识点，没有弱项时退回通用说法。 */
const quickPresets = computed(() => {
  const name = (weakPoints.value[0] || priorities.value[0])?.name
  return [
    name ? `每天 2 道 ${name} 题` : '每天 2 道同类题',
    '每天口述 1 个解题步骤',
    '周末复做 2 道错题',
  ]
})
/** 失败提示统一换算：限流单独说明，凭据失效沿用后端原话。 */
function followupFailure(error: unknown) {
  const status = (error as { response?: { status?: number } })?.response?.status
  if (status === 429) return '操作过于频繁，请稍后再试'
  const message = (error as { message?: string })?.message || ''
  return message.includes('凭证') ? message : '提交失败，请稍后再试'
}
/** 静默上报已读：失败按未读处理，不提示也不影响报告渲染。 */
async function markViewed() {
  if (!followupCredential.value) return
  try {
    const { data } = await reportFollowup({
      kind: followupKind.value, credential: followupCredential.value, event: 'view' }, { silent: true })
    followupState.value = data
  } catch { /* 已读上报失败不打扰家长 */ }
}
async function submitAction() {
  const text = draft.value.trim()
  if (!text || actionSubmitting.value) return
  actionSubmitting.value = true
  actionNotice.value = ''
  actionError.value = ''
  try {
    const { data } = await reportFollowup({
      kind: followupKind.value, credential: followupCredential.value, event: 'action', text })
    followupState.value = data
    actionNotice.value = '约定已提交，可修改后再次提交'
  } catch (error) { actionError.value = followupFailure(error) }
  finally { actionSubmitting.value = false }
}
async function submitReview() {
  if (!reviewResult.value || reviewSubmitting.value) return
  reviewSubmitting.value = true
  reviewNotice.value = ''
  reviewError.value = ''
  try {
    const { data } = await reportFollowup({
      kind: followupKind.value, credential: followupCredential.value, event: 'review',
      result: reviewResult.value, text: reviewText.value.trim() || undefined })
    followupState.value = data
    reviewNotice.value = '回顾已提交'
  } catch (error) { reviewError.value = followupFailure(error) }
  finally { reviewSubmitting.value = false }
}
/** 历史默认折叠，首次展开时才请求；失败后再次展开可重试。 */
async function toggleHistory() {
  historyOpen.value = !historyOpen.value
  if (!historyOpen.value || history.value || historyLoading.value) return
  historyLoading.value = true
  historyError.value = ''
  try {
    const { data } = await reportFollowupHistory({
      kind: followupKind.value, credential: followupCredential.value, limit: 8 })
    history.value = data
  } catch (error) { historyError.value = followupFailure(error) }
  finally { historyLoading.value = false }
}
/** 已提交的回执回填输入框，方便家长在原有约定上修改。 */
watch(followupState, state => {
  if (state?.action?.text && !draft.value) draft.value = state.action.text
  const reviewed = state?.review
  if (reviewed && reviewResult.value === '') {
    reviewResult.value = reviewed.result as FollowupResultCode
    reviewText.value = reviewed.text || ''
  }
})

onMounted(async () => {
  if (!code.value && !token.value) {
    failed.value = '链接缺少访问凭证，请联系老师重新分享。'; loading.value = false; return
  }
  try {
    const { data } = code.value ? await reportByCode(code.value) : await sharedReport(token.value)
    studentName.value = data.studentName
    period.value = data.period || 'week'
    report.value = data.report
    if (code.value) localStorage.setItem('report-share-code', code.value)
    else localStorage.setItem('report-share-last', token.value)
    void markViewed()
  } catch {
    failed.value = code.value ? '访问码无效或已停用，请联系老师确认。' : '链接已失效或无权查看，请联系老师重新分享。'
  } finally { loading.value = false }
})
</script>

<template>
  <main class="parent-report share-page" v-loading="loading">
    <div class="share-toolbar no-export">
      <span>由老师分享，仅供查看 · <router-link to="/report/access">家长入口</router-link></span>
      <div>
        <el-button v-if="report" :loading="exporting" @click="saveReportImage">保存长图</el-button>
        <a v-if="report" class="pdf-link" :href="pdfUrl" target="_blank" rel="noopener">下载 PDF</a>
        <el-button v-if="report" @click="printReport">打印</el-button>
      </div>
    </div>

    <el-alert v-if="failed" :title="failed" type="error" :closable="false" />

    <article v-if="report" ref="sheetRef" class="report-sheet">
      <header class="report-hero">
        <div class="hero-copy">
          <span class="hero-eyebrow">LEARNING REPORT · {{ periodLabel }}</span>
          <h1>{{ studentName || '学生' }}</h1>
          <p class="hero-sub">{{ report.current.from }} — {{ report.current.to }}　数据截至 {{ report.latestAnswerDate || report.current.to }}</p>
        </div>
        <div class="hero-score">
          <b>{{ currentRate }}</b>
          <span>有效题正确率</span>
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
        <div class="verdict">
          <p class="verdict-main">{{ statusText }}</p>
          <p>本期完成 {{ report.current.papers }} 次练习，共 {{ assessed }} 道题纳入结果分析，题目正确率为 {{ currentRate }}。</p>
          <div class="verdict-hint">
            <strong>家长先看这里</strong>
            <span>优先关注下方的重点问题与复习计划，不要只看单次正确率。</span>
          </div>
        </div>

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
              <li v-for="(question, index) in actionQuestions" :key="`${question.practiceId}-${question.questionId}`"
                class="action-question">
                <span class="action-no">{{ String(index + 1).padStart(2, '0') }}</span>
                <span class="action-title">{{ question.title }}</span>
                <span class="action-qno">第 {{ question.questionNo }} 题</span>
              </li>
            </ol>
            <p class="action-foot">原题需老师在系统中打开，家长可先按上面的说法陪孩子复述一遍。</p>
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
        <StudyTrend :weeks="trendWeeks" />
      </section>

      <section class="report-section">
        <div class="section-head"><span class="index">04</span><h2>诊断</h2></div>
        <div class="block" v-if="causes.length">
          <h3>主要错因</h3>
          <table>
            <thead><tr><th>错因</th><th>本期</th><th>上期</th></tr></thead>
            <tbody><tr v-for="cause in causes" :key="cause.name"><td>{{ cause.name }}</td><td><b>{{ cause.current }}</b></td><td>{{ cause.previous }}</td></tr></tbody>
          </table>
        </div>
      </section>

      <section class="report-section">
        <div class="section-head"><span class="index">05</span><h2>重点与行动</h2></div>
        <div class="block" v-if="weakPoints.length">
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
            </article>
          </div>
        </div>
        <div class="block">
          <h3>家长可以这样配合</h3>
          <div class="plan-box">
            <ol><li v-for="tip in tips" :key="tip">{{ tip }}</li></ol>
          </div>
        </div>
      </section>

      <section class="report-section">
        <div class="section-head"><span class="index">06</span><h2>本周约定</h2></div>

        <div class="followup-card">
          <div class="action-head">
            <span class="action-badge">AGREEMENT</span>
            <h3>本周约定</h3>
            <p>和孩子定一个这周能一起完成的小目标</p>
          </div>
          <div class="followup-body">
            <div class="followup-quick no-export">
              <button v-for="preset in quickPresets" :key="preset" type="button" class="followup-quick-item"
                @click="draft = preset">{{ preset }}</button>
            </div>
            <div class="followup-input no-export">
              <textarea v-model="draft" :maxlength="draftLimit" rows="3"
                placeholder="例如：每天陪孩子做 2 道分数题，做完让他口述思路"></textarea>
              <span class="followup-count">{{ draft.length }}/{{ draftLimit }}</span>
            </div>
            <div class="followup-actions no-export">
              <button type="button" class="followup-submit" :disabled="actionSubmitting || !draft.trim()"
                @click="submitAction">{{ actionSubmitting ? '提交中…' : '提交约定' }}</button>
              <span v-if="actionNotice" class="followup-msg ok">{{ actionNotice }}</span>
              <span v-if="actionError" class="followup-msg error">{{ actionError }}</span>
            </div>
            <p v-if="followupState?.action" class="followup-receipt">
              已提交 · {{ followupState.action.at }}<br>{{ followupState.action.text }}
            </p>
          </div>
        </div>

        <div v-if="period === 'week'" class="followup-card">
          <div class="action-head">
            <span class="action-badge">REVIEW</span>
            <h3>周末回顾</h3>
            <p>这周的约定完成得怎么样？</p>
          </div>
          <div class="followup-body">
            <div class="followup-choices no-export">
              <button v-for="choice in reviewChoices" :key="choice.value" type="button"
                :class="['followup-choice', { active: reviewResult === choice.value }]"
                @click="reviewResult = choice.value">{{ choice.label }}</button>
            </div>
            <div class="followup-input no-export">
              <textarea v-model="reviewText" :maxlength="draftLimit" rows="2"
                placeholder="一句话记下这周的情况（可不填）"></textarea>
              <span class="followup-count">{{ reviewText.length }}/{{ draftLimit }}</span>
            </div>
            <div class="followup-actions no-export">
              <button type="button" class="followup-submit" :disabled="reviewSubmitting || !reviewResult"
                @click="submitReview">{{ reviewSubmitting ? '提交中…' : '提交回顾' }}</button>
              <span v-if="reviewNotice" class="followup-msg ok">{{ reviewNotice }}</span>
              <span v-if="reviewError" class="followup-msg error">{{ reviewError }}</span>
            </div>
            <p v-if="followupState?.review" class="followup-receipt">
              <span :class="['followup-result', resultTone(followupState.review.result)]">{{
                resultLabel(followupState.review.result) }}</span>
              · {{ followupState.review.at }}<template v-if="followupState.review.text"><br>{{ followupState.review.text }}</template>
            </p>
          </div>
        </div>

        <div class="followup-history no-export">
          <button type="button" class="followup-history-toggle" @click="toggleHistory">
            <span>{{ historyOpen ? '收起历史约定' : '历史约定（近 8 次）' }}</span>
            <span class="followup-history-arrow">{{ historyOpen ? '▲' : '▼' }}</span>
          </button>
          <div v-if="historyOpen" class="followup-history-body">
            <p v-if="historyLoading" class="followup-empty">正在加载…</p>
            <p v-else-if="historyError" class="followup-msg error">{{ historyError }}</p>
            <template v-else-if="history">
              <p v-if="history.items.length" class="followup-history-summary">
                近 {{ history.windowDays }} 天 · 已读 {{ history.summary.viewed }}/{{ history.summary.periods }}
                · 约定 {{ history.summary.actioned }} · 回顾 {{ history.summary.reviewed }}<template
                  v-if="history.summary.doneRate != null"> · 完成率 {{ history.summary.doneRate }}%</template>
              </p>
              <ul v-if="history.items.length" class="followup-item-list">
                <li v-for="item in history.items" :key="`${item.periodKey}-${item.subject}`" class="followup-item">
                  <div class="followup-item-head">
                    <b>{{ item.periodLabel }}</b>
                    <span class="followup-item-subject">{{ item.subjectName }}</span>
                    <span :class="['followup-result', resultTone(item.review?.result)]">{{
                      resultLabel(item.review?.result) }}</span>
                  </div>
                  <p class="followup-item-text">{{ item.action?.text || '这个周期没有写下约定' }}</p>
                  <small v-if="item.review?.text" class="followup-item-note">{{ item.review.text }}</small>
                </li>
              </ul>
              <p v-else class="followup-empty">还没有历史约定，本周可以先定一个</p>
            </template>
          </div>
        </div>
      </section>

      <section class="data-note">
        <strong>报告说明</strong>
        <p>报告只使用已完成批改的题目。未作答会计入结果，作答证据不足的题目单独标记，不直接作为孩子能力判断。</p>
      </section>
    </article>
  </main>
</template>

<style scoped src="@/styles/report-sheet.css"></style>

<style scoped>
.share-page { padding-top: 18px; }
.share-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 16px;
  padding: 10px 12px;
  background: #fff;
  border: 1px solid #e4ebf1;
  border-radius: 12px;
  box-shadow: 0 1px 2px rgba(15, 23, 42, .04);
  color: #64748b;
  font-size: 12.5px;
}
.share-toolbar > div { display: flex; gap: 8px; align-items: center; }
.share-toolbar a { color: #0e7490; text-decoration: none; }
.share-toolbar a:hover { text-decoration: underline; }
.pdf-link { display: inline-flex; align-items: center; height: 32px; padding: 0 15px; border: 1px solid #dcdfe6; border-radius: 4px; color: #0b3540; text-decoration: none; font-size: 14px; background: #fff; }
.share-toolbar a.pdf-link:hover { border-color: #0e7490; color: #0e7490; text-decoration: none; }
@media print {
  .share-toolbar { display: none !important; }
}
</style>
