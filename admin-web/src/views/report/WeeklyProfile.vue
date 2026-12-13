<script setup lang="ts">
import { computed, onActivated, onDeactivated, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import { useUserStore } from '@/stores/modules/user'
import { practiceManagedStudents, practiceMistakes, weeklyStudy, weeklyStudyPlan } from '@/api/exam'
import type { ManagedStudent, MistakeRecord, StudyEvidence, StudyFilters, StudyOutcome, WeeklyPlan, WeeklyStudy } from '@/api/exam'
import { practiceSubjects } from '@/api/practiceSubjects'
import { usePracticeEvents } from '@/composables/usePracticeEvents'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import QuestionText from '@/components/QuestionText.vue'
import QuestionFigures from '@/components/QuestionFigures.vue'
import MathText from '@/components/MathText.vue'
import StudyRadar from '@/components/StudyRadar.vue'

const route = useRoute()
const router = useRouter()
function backToStudents() {
  const previous = router.options.history.state.back
  if (typeof previous === 'string' && router.resolve(previous).name === 'StudentList') router.back()
  else void router.push({ name: 'StudentList' })
}
const user = useUserStore()
const permissions = usePermissionStore()
const canGeneratePlan = computed(() => !permissions.effective.readOnlyPages.includes(route.path))
const role = computed(() => user.userInfo?.role || localStorage.getItem('role') || '')
const studentProfile = computed(() => route.name === 'ReportMine' && (role.value || user.userInfo?.userType) === 'STUDENT')
const managed = computed(() => route.name === 'ReportStudent' &&
  ['SUPER_ADMIN', 'ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN', 'TEACHER'].includes(role.value))
const students = ref<ManagedStudent[]>([])
const studentsLoading = ref(false)
const studentId = computed(() => managed.value && typeof route.query.studentId === 'string' ? route.query.studentId : '')
const studentName = computed(() => students.value.find(student => String(student.id) === studentId.value)?.name)
const subject = ref('')
const week = ref('')
const report = ref<WeeklyStudy>()
const plan = ref<WeeklyPlan>()
const loading = ref(false)
const failed = ref(false)
const planLoading = ref(false)
const planFailed = ref(false)
const evidenceVisible = ref(false)
const evidenceTitle = ref('')
const evidenceList = ref<StudyEvidence[]>([])
const evidenceSelected = ref<MistakeRecord>()
const evidenceLoading = ref(false)
const evidenceFailed = ref(false)
const tiers = ['基础', '进阶', '拓展']
const weakPoints = computed(() => (report.value?.points ?? [])
  .filter(point => point.currentCount > point.currentCorrect && point.evidence.length)
  .slice(0, 6))
const linkedWeakPoints = computed(() => {
  const points = weakPoints.value
  const evidenceKeys = (point: typeof points[number]) =>
    new Set(point.evidence.map(item => `${item.practiceId}:${item.questionId}`))
  return points.flatMap((from, index) => {
    const keys = evidenceKeys(from)
    return points.slice(index + 1).flatMap(to => {
      const evidence = to.evidence.filter(item => keys.has(`${item.practiceId}:${item.questionId}`))
      return evidence.length ? [{ from, to, evidence }] : []
    })
  })
})
const showAll = ref(false)
let active = false
let request = 0
let planRequest = 0
let evidenceRequest = 0
let planSignature = ''
let planRetry: ReturnType<typeof setTimeout> | undefined

const period = ref<NonNullable<StudyFilters['period']>>('week')
const periodName = computed(() => ({ week: '周', month: '月', quarter: '季度' })[period.value])
const filters = (): StudyFilters => ({
  studentId: managed.value ? studentId.value || undefined : undefined,
  week: week.value || undefined,
  period: period.value,
  subject: subject.value || undefined
})
const subjectsByCode: Record<string, string> = practiceSubjects
const historyReviews = computed(() => (report.value?.reviewEvidence ?? [])
  .filter(item => item.pointId === history.value?.id.normalize('NFKC')))
const complexityLabels = ['复杂度未标记', '基础题 · 直接应用', '中档题 · 变形', '难题 · 拓展']
const complexityOutcomes = [
  { key: 'correct', label: '答对' },
  { key: 'wrong', label: '答错' },
  { key: 'blank', label: '未作答' },
  { key: 'review', label: '未判定' },
] as const
const complexityRows = computed(() => (report.value?.complexityResults ?? []).map(row => ({
  ...row,
  wrong: row.graded - row.correct,
  assessed: row.graded + row.blank,
  total: row.graded + row.blank + row.review,
})))
// 题目难度（1 简单 / 2 中等 / 3 困难），未标注难度单列为 0
const difficultyLabels = ['未标注', '简单', '中等', '困难']
const difficultyRows = computed(() => (report.value?.difficultyResults ?? []).map(row => ({
  ...row,
  wrong: row.graded - row.correct,
  assessed: row.graded + row.blank,
  total: row.graded + row.blank + row.review,
})))
// 没有题目的难度档位不占行，避免出现整行 0 的干扰项
const visibleDifficultyRows = computed(() => difficultyRows.value.filter(row => row.total > 0))
// 近 30 天出现过错误或未完成的知识点，后端已按状态和最近错误时间排序，此处不截断
const masteryPoints = computed(() => report.value?.masteryPoints ?? [])
const masteryTagType = (status: string): 'success' | 'warning' | 'info' | 'danger' => status === '未掌握' ? 'danger'
  : status === '遗忘' ? 'warning' : status === '待巩固' ? 'info'
    : status === '已掌握' ? 'success' : 'info'
const masteryCauses = (point: NonNullable<WeeklyStudy['masteryPoints']>[number]) =>
  point.causes.slice(0, 3).map(item => `${item.name} ${item.count}`).join(' · ') || point.lastCause || '—'
const reasonTags = ['计算错误', '概念不清', '步骤缺失', '审题错误', '未作答']
function reasonTag(text?: string) {
  const match = (text ?? '').trim().match(/^【([^】]{2,6})】/)
  return match && reasonTags.includes(match[1]!) ? match[1]! : ''
}
function reasonBody(text?: string) {
  const tag = reasonTag(text)
  return tag ? (text ?? '').trim().slice(tag.length + 2).trim() : (text ?? '').trim()
}
function reasonTagType(text?: string): 'success' | 'warning' | 'info' | 'danger' {
  switch (reasonTag(text)) {
    case '概念不清': return 'danger'
    case '未作答': return 'info'
    default: return 'warning'
  }
}
const complexityFocus = computed(() => {
  const basic = complexityRows.value.find(row => row.level === 1)
  const intermediate = complexityRows.value.find(row => row.level === 2)
  const advanced = complexityRows.value.find(row => row.level === 3)
  const minAssessed = 5
  const stableRate = 0.8

  if (!basic || basic.assessed < minAssessed) {
    return { label: '样本不足', advice: '先补做几道基础新题，再判断当前适合从哪一档开始练习。' }
  }
  if (basic.correct / basic.assessed < stableRate) {
    return { label: '基础巩固', advice: '回看基础题具体错在哪一步，针对反复出错的公式、读题条件或运算步骤做短练，再用新题验证。' }
  }
  if (!intermediate || intermediate.assessed < minAssessed) {
    return { label: '样本不足', advice: '本期基础题表现达到参考线。补做中档变形题，观察条件改变后能否选对方法。' }
  }
  if (intermediate.correct / intermediate.assessed < stableRate) {
    return { label: '变式进阶', advice: '从一道会做的基础题出发，每次改变一个条件，练习辨认题目结构、选择方法和衔接步骤。' }
  }
  if (!advanced || advanced.assessed < minAssessed) {
    return { label: '综合拓展', advice: '基础题和中档题均达到参考线。可以尝试综合题，积累拆题、建模和检验结论的证据。' }
  }
  return { label: '综合拓展', advice: advanced.correct / advanced.assessed < stableRate
    ? '按关键小问拆解尝试过的难题，找出卡在建模、策略选择还是结论检验，再练对应步骤。'
    : '三档均达到参考线。可以尝试陌生情境或多解题，练习比较解法并检验结论。' }
})
const subjectLabel = (code: string) => subjectsByCode[code] || (code === 'Math' ? '数学' : code)
const dateLabel = (date: string) => date.slice(5).replace('-', '/')
const today = () => new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format()
const calendarDate = (value: string) => {
  const local = new Date(value)
  return new Intl.DateTimeFormat('sv-SE', { timeZone: 'UTC' }).format(local)
}
function periodDate(direction: number) {
  const start = report.value?.current.from
  if (!start) return ''
  const date = new Date(start + 'T00:00:00Z')
  if (period.value === 'week') date.setUTCDate(date.getUTCDate() + 7 * direction)
  else date.setUTCMonth(date.getUTCMonth() + (period.value === 'month' ? 1 : 3) * direction)
  return calendarDate(date.toISOString())
}
function movePeriod(direction: number) {
  const date = periodDate(direction)
  if (date && date <= today()) week.value = date
}
const canAdvance = computed(() => !!report.value && periodDate(1) <= today())

const per20 = (count: number, total: number) => total ? 20 * count / total : 0
const percent = (count: number, total: number) => total ? Math.round(100 * count / total) + '%' : '—'
const trendId = ref('')
const pointTrend = computed(() => report.value?.pointTrends?.find(item => item.id === trendId.value)
  ?? report.value?.pointTrends?.[0])
const pointTimeline = computed(() => {
  const groups = new Map<string, { correct: number; assessed: number }>()
  for (const observation of pointTrend.value?.observations ?? []) {
    const day = observation.time.slice(0, 10)
    const date = new Date(day + 'T00:00:00Z')
    if (period.value === 'week') date.setUTCDate(date.getUTCDate() - (date.getUTCDay() + 6) % 7)
    const key = period.value === 'week' ? calendarDate(date.toISOString())
      : period.value === 'month' ? day.slice(0, 7)
        : `${day.slice(0, 4)} 年第 ${Math.ceil((date.getUTCMonth() + 1) / 3)} 季度`
    const row = groups.get(key) ?? { correct: 0, assessed: 0 }
    if (observation.outcome === 'correct') row.correct++
    if (['correct', 'wrong'].includes(observation.outcome)) row.assessed++
    groups.set(key, row)
  }
  return [...groups.entries()].slice(0, 8).reverse()
})
const historyId = ref('')
const histories = computed(() => report.value?.histories ?? [])
const history = computed(() => histories.value.find(item => item.id === historyId.value)
  ?? histories.value.find(item => item.findings.length) ?? histories.value[0])
const outcomeLabels: Record<StudyOutcome, string> = {
  correct: '答对', wrong: '答错', blank: '未作答', uncertain: '证据不足'
}
function viewQuestion(question: StudyEvidence) {
  void router.push({ name: 'ExamResult', query: {
    practiceId: question.practiceId, questionId: question.questionId, studentId: studentId.value || undefined
  } })
}
const historicalSubjects = ref<string[]>([])
const subjectOptions = computed(() => [...new Set([
  ...Object.keys(practiceSubjects), ...historicalSubjects.value, ...(subject.value ? [subject.value] : []),
])])
const fallbackToHistory = ref(false)
const hasAnswers = (period: WeeklyStudy['current']) => period.graded + period.blank + period.review > 0
const subjectResults = computed(() => report.value?.subjectResults ?? [])
const assessedPoints = computed(() => (report.value?.points ?? []).filter(point => point.currentCount > 0))
const radarAxes = computed(() => subject.value
  ? assessedPoints.value.slice(0, 6).map(point => ({
      name: point.name, rate: Math.round(100 * point.currentCorrect / point.currentCount)
    }))
  : subjectResults.value.filter(row => Number(row.graded) + Number(row.blank) > 0).map(row => ({
      name: subjectLabel(row.subject), rate: Math.round(100 * Number(row.correct) / (Number(row.graded) + Number(row.blank)))
    })))
const maxBar = computed(() => report.value
  ? Math.max(1, ...report.value.causes.flatMap(c => [per20(c.current, report.value!.current.graded),
      per20(c.previous, report.value!.previous.graded)]))
  : 1)
const barWidth = (count: number, total: number) => percent(per20(count, total), maxBar.value)
const causeRate = (count: number, total: number) => total
  ? `${per20(count, total).toFixed(1)} 次 / 20 题（实际 ${count}/${total}）`
  : '无已判定作答'
const gains = computed(() => (report.value?.points || []).filter(point =>
  ['掌握有提升', '有进步迹象'].includes(point.change)).slice(0, 4))
const priority = computed(() => (report.value?.points || []).find(point =>
  point.tier === '基础' && point.evidence.length && point.currentStatus !== '基本掌握'))
function tierPoints(tier: string) {
  const rows = report.value?.points.filter(point => point.tier === tier) || []
  return showAll.value ? rows : rows.slice(0, 5)
}

async function loadPlan(parameters: StudyFilters, signature: string, generate = false) {
  const id = ++planRequest
  planLoading.value = true
  planFailed.value = false
  try {
    const response = await weeklyStudyPlan(parameters, generate)
    if (id !== planRequest || !active) return
    plan.value = response.data
    if (response.data.source === 'pending' && generate) {
      planRetry = setTimeout(() => { if (active && signature === planSignature) void loadPlan(parameters, signature) }, 2500)
    }
  } catch {
    if (id === planRequest) planFailed.value = true
  } finally { if (id === planRequest) planLoading.value = false }
}

async function refresh(clear = false) {
  if (!active || (route.name !== 'ReportStudent' && route.name !== 'ReportMine')
      || (route.name === 'ReportStudent' && (!managed.value || !studentId.value))) return
  const id = ++request
  if (clear) {
    report.value = undefined
    plan.value = undefined
    planSignature = ''
    planRequest++
    clearTimeout(planRetry)
    showAll.value = false
    historyId.value = ''
  }
  loading.value = true
  failed.value = false
  let parameters = filters()
  try {
    let { data } = await weeklyStudy(parameters)
    if (id !== request || !active) return
    historicalSubjects.value = data.subjects
    const latestDate = data.latestAnswerDate
    fallbackToHistory.value = false
    if (!parameters.week && !hasAnswers(data.current) && latestDate && latestDate < data.current.from) {
      parameters = { ...parameters, week: latestDate }
      const response = await weeklyStudy(parameters)
      if (id !== request || !active) return
      data = response.data
      fallbackToHistory.value = true
    }
    report.value = data
    const signature = JSON.stringify([parameters, data.week, data.latest,
      data.current, data.previous, data.causes, data.points])
    if (period.value === 'week' && signature !== planSignature) {
      planSignature = signature
      plan.value = undefined
      clearTimeout(planRetry)
      void loadPlan(parameters, signature)
    }
  } catch {
    if (id === request) failed.value = true
  } finally { if (id === request) loading.value = false }
}

async function loadStudents() {
  if (!managed.value) return
  studentsLoading.value = true
  try {
    students.value = (await practiceManagedStudents()).data || []
  } catch { students.value = [] }
  finally { studentsLoading.value = false }
}

function openEvidence(title: string, entries: StudyEvidence[]) {
  if (!entries.length) return
  evidenceTitle.value = title
  evidenceList.value = entries
  evidenceVisible.value = true
  void loadEvidence(entries[0]!)
}

async function loadEvidence(entry: StudyEvidence) {
  const id = ++evidenceRequest
  evidenceSelected.value = undefined
  evidenceFailed.value = false
  evidenceLoading.value = true
  try {
    const { data } = await practiceMistakes(1, 1, managed.value ? studentId.value : undefined,
      { practiceId: entry.practiceId, questionId: entry.questionId })
    if (id === evidenceRequest) {
      evidenceSelected.value = data.records[0]
      evidenceFailed.value = !evidenceSelected.value
    }
  } catch { if (id === evidenceRequest) evidenceFailed.value = true }
  finally { if (id === evidenceRequest) evidenceLoading.value = false }
}
function closeEvidence() {
  evidenceRequest++
  evidenceSelected.value = undefined
  evidenceVisible.value = false
}

onActivated(() => {
  active = true
  void loadStudents()
  void refresh()
})
onDeactivated(() => {
  active = false
  request++
  planRequest++
  planSignature = ''
  clearTimeout(planRetry)
  closeEvidence()
})
onUnmounted(() => {
  clearTimeout(planRetry)
  clearInterval(poll)
})
watch([studentId, subject, week], () => { if (active) { closeEvidence(); void refresh(true) } })
const live = usePracticeEvents(() => { void refresh() }, studentId)
const poll = setInterval(() => {
  if (active && !live.value && !week.value && !loading.value) void refresh()
}, 45000)
</script>

<template>
  <section class="profile" :class="{ 'role-workspace': studentProfile }" v-loading="loading && !report">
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
      </div>
    </header>

    <el-alert v-if="failed" title="学情报告加载失败" type="error" :closable="false">
      <el-button link type="primary" @click="refresh()">重试</el-button>
    </el-alert>
    <el-empty v-else-if="managed && !studentId && !studentsLoading" description="请选择可查看的学生" />
    <template v-if="report">
      <p v-if="fallbackToHistory" class="muted">
        本期暂无逐题作答，正在显示最近有记录的周期（{{ report.current.from }} 至 {{ report.current.to }}）。
      </p>
      <p v-else-if="!hasAnswers(report.current)" class="muted">
        {{ subject ? subjectLabel(subject) + '在所选周期没有逐题作答记录。' : '所选周期没有逐题作答记录。' }}
        <el-button v-if="report.latestAnswerDate" link type="primary"
          @click="week = report.latestAnswerDate ?? ''">查看最近有记录的周期</el-button>
      </p>
      <section class="panel">
        <div class="section-head">
          <h3>{{ subject ? subjectLabel(subject) + ' · 知识点掌握' : '各学科表现对比' }}</h3>
          <el-button v-if="subject" link type="primary" @click="subject = ''">返回全部学科</el-button>
        </div>
        <p v-if="radarAxes.length" class="muted">{{ subject
          ? '展示本期最多 6 个已评估知识点，各项样本量见下表。'
          : '按本期作答统计。未作答计错，点击学科可查看单科详情。' }}</p>
        <StudyRadar v-if="radarAxes.length >= 3" :axes="radarAxes" />
        <p v-if="!subject && radarAxes.length > 0 && radarAxes.length < 3" class="muted">
          本期有 {{ radarAxes.length }} 科可比较。雷达图需要至少 3 科有作答数据，可切换月份或季度查看。
        </p>
        <ul v-if="radarAxes.length > 0 && radarAxes.length < 3" class="complexity-chart">
          <li v-for="axis in radarAxes" :key="axis.name">
            <div class="complexity-heading"><strong>{{ axis.name }}</strong><span>{{ axis.rate }}%</span></div>
            <el-progress :percentage="axis.rate" :show-text="false" :aria-label="axis.name + '正确率'" />
          </li>
        </ul>
        <p v-if="!radarAxes.length" class="muted">{{ subject ? '本期暂无可用于掌握统计的知识点作答。' : '本期暂无可统计正确率的学科作答。' }}</p>
        <el-table v-if="subjectResults.length" :data="subjectResults" row-key="subject" size="small">
          <el-table-column label="学科" min-width="110">
            <template #default="{ row }"><el-button link type="primary" @click="subject = row.subject">{{ subjectLabel(row.subject) }}</el-button></template>
          </el-table-column>
          <el-table-column label="本期答对" min-width="95">
            <template #default="{ row }">{{ Number(row.graded) + Number(row.blank) ? row.correct + '/' + (Number(row.graded) + Number(row.blank)) : '无已判定作答' }}</template>
          </el-table-column>
          <el-table-column label="正确率" min-width="80">
            <template #default="{ row }">{{ percent(row.correct, Number(row.graded) + Number(row.blank)) }}</template>
          </el-table-column>
          <el-table-column prop="blank" label="未作答" min-width="75" />
          <el-table-column prop="review" label="未判定" min-width="75" />
        </el-table>
        <el-table v-if="subject && assessedPoints.length" :data="assessedPoints.slice(0, 6)" row-key="id" size="small">
          <el-table-column prop="name" label="知识点" min-width="125" />
          <el-table-column label="本期答对" min-width="85">
            <template #default="{ row }">{{ row.currentCorrect }}/{{ row.currentCount }}</template>
          </el-table-column>
          <el-table-column prop="currentStatus" label="掌握状态" min-width="110" />
          <el-table-column label="题目依据" min-width="95">
            <template #default="{ row }">
              <el-button v-if="row.evidence.length" link type="primary" @click="openEvidence(row.name + ' · 错题', row.evidence)">查看错题</el-button>
              <span v-else>—</span>
            </template>
          </el-table-column>
        </el-table>
      </section>
      <section class="panel">
        <div class="section-head"><h3>本期题目复杂度</h3></div>
        <p v-if="!report.current.graded && !report.current.blank && !report.current.review" class="muted">所选周期暂无作答数据。可以切换月份或季度查看更多记录。</p>
        <p v-else-if="!complexityRows.length" class="muted">当前报告未返回题目复杂度数据。</p>
        <template v-else>
          <figure class="accuracy-figure">
            <figcaption>各档题目正确率</figcaption>
            <div class="accuracy-chart">
              <div class="accuracy-axis" aria-hidden="true"><span>100%</span><span>50%</span><span>0%</span></div>
              <ul class="accuracy-columns">
                <li v-for="row in complexityRows.filter(item => item.level >= 1 && item.level <= 3)" :key="row.level">
                  <strong>{{ row.assessed ? percent(row.correct, row.assessed) : '暂无样本' }}</strong>
                  <div class="accuracy-plot" aria-hidden="true">
                    <span v-if="row.assessed" class="accuracy-column" :class="{ 'zero-rate': row.correct === 0 }"
                      :style="{ height: `${100 * row.correct / row.assessed}%` }" />
                  </div>
                  <span>{{ complexityLabels[row.level].split(' · ')[0] }}</span>
                  <small v-if="row.assessed" class="muted">答对 {{ row.correct }}/{{ row.assessed }} 题</small>
                </li>
              </ul>
            </div>
          </figure>
          <p class="muted">每条横幅展示该档题目的作答分布。正确率中未作答计错，未判定单列。</p>
          <ul class="complexity-chart">
            <li v-for="row in complexityRows.filter(item => item.level !== 0 || item.total > 0)" :key="row.level">
              <div class="complexity-heading">
                <strong>{{ complexityLabels[row.level] }}</strong>
                <span>正确率 {{ percent(row.correct, row.assessed) }} · 共 {{ row.total }} 题</span>
              </div>
              <div class="complexity-track" aria-hidden="true">
                <span v-for="outcome in complexityOutcomes" :key="outcome.key" :data-outcome="outcome.key"
                  :style="{ width: row.total ? `${100 * row[outcome.key] / row.total}%` : '0%' }" />
              </div>
              <div class="complexity-counts">
                <span v-for="outcome in complexityOutcomes" :key="outcome.key">
                  <i :data-outcome="outcome.key" aria-hidden="true"></i>{{ outcome.label }} {{ row[outcome.key] }}
                </span>
              </div>
            </li>
          </ul>
          <div class="complexity-advice">
            <strong>本期学习重点 · {{ complexityFocus.label }}</strong>
            <p>{{ complexityFocus.advice }}</p>
            <small class="muted">按所选范围的本期表现生成。每档至少 5 道可统计题，80% 为阶段参考线。</small>
          </div>
        </template>
      </section>
      <section class="panel">
        <div class="section-head"><h3>按难度统计对错</h3></div>
        <p v-if="!report.current.graded && !report.current.blank && !report.current.review" class="muted">所选周期暂无作答数据。可以切换月份或季度查看更多记录。</p>
        <p v-else-if="!visibleDifficultyRows.length" class="muted">当前报告未返回题目难度数据。</p>
        <template v-else>
          <el-table :data="visibleDifficultyRows" row-key="level" size="small">
            <el-table-column label="难度" min-width="100">
              <template #default="{ row }">{{ difficultyLabels[row.level] }}</template>
            </el-table-column>
            <el-table-column prop="total" label="题数" width="80" align="center" />
            <el-table-column prop="correct" label="正确" width="80" align="center" />
            <el-table-column prop="wrong" label="错误" width="80" align="center" />
            <el-table-column prop="blank" label="未作答" width="90" align="center" />
            <el-table-column prop="review" label="未判定" width="90" align="center" />
            <el-table-column label="正确率" width="90" align="center">
              <template #default="{ row }">{{ percent(row.correct, row.assessed) }}</template>
            </el-table-column>
          </el-table>
          <p class="muted">正确率按已判定作答与确认未作答合计计算（未作答计错），未判定单列。</p>
        </template>
      </section>
      <section class="panel">
        <div class="section-head">
          <h3>近期薄弱知识点</h3>
          <span class="muted">近 30 天出现答错、空白或未判定的知识点，全部列出</span>
        </div>
        <p v-if="!masteryPoints.length" class="muted">近 30 天没有需要关注的知识点。</p>
        <template v-else>
          <el-table :data="masteryPoints" row-key="id" size="small">
            <el-table-column label="知识点" min-width="150">
              <template #default="{ row }">
                {{ row.name }} <small class="muted">{{ subjectLabel(row.subject) }}</small>
              </template>
            </el-table-column>
            <el-table-column label="状态" min-width="120">
              <template #default="{ row }">
                <el-tag size="small" :type="masteryTagType(row.status)">{{ row.status }}</el-tag>
                <el-tag v-if="row.flag" size="small" type="warning" effect="plain">{{ row.flag }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="趋势" width="65" align="center">
              <template #default="{ row }"><span class="mastery-trend" :data-trend="row.trend">{{ row.trend }}</span></template>
            </el-table-column>
            <el-table-column label="加权正确率" width="100" align="center">
              <template #default="{ row }">{{ row.sampleCount ? row.rate + '%' : '—' }}</template>
            </el-table-column>
            <el-table-column label="近 10 次" width="90" align="center">
              <template #default="{ row }">{{ row.recentCount ? row.recentCorrect + '/' + row.recentCount : '—' }}</template>
            </el-table-column>
            <el-table-column label="最近错误" width="105">
              <template #default="{ row }">{{ row.lastWrongAt ? row.lastWrongAt.slice(0, 10) : '—' }}</template>
            </el-table-column>
            <el-table-column label="主要错因" min-width="150">
              <template #default="{ row }">{{ masteryCauses(row) }}</template>
            </el-table-column>
            <el-table-column label="错题" width="85">
              <template #default="{ row }">
                <el-button v-if="row.evidence.length" link type="primary"
                           @click="openEvidence(row.name + ' · 近期错题', row.evidence)">查看</el-button>
                <span v-else>—</span>
              </template>
            </el-table-column>
          </el-table>
          <p class="muted">
            状态按近 180 天作答的衰减加权正确率判定：低于 60% 为未掌握，60%–85% 为待巩固，达到 85% 且最近一次答对为已掌握。
            最近一次答错不足 14 天标记「粗心」，超过 45 天降为「遗忘」；最近错因为「概念不清」时降一档。
          </p>
        </template>
      </section>
      <section v-if="pointTrend" class="panel">
        <div class="section-head">
          <h3>逐题知识点表现</h3>
          <el-select :model-value="pointTrend.id" aria-label="选择知识点" @update:model-value="trendId = $event">
            <el-option v-for="item in report.pointTrends" :key="item.id" :label="item.name" :value="item.id" />
          </el-select>
        </div>
        <p>本期各应用复杂度的正确率</p>
        <div class="complexity-counts">
          <span v-for="row in pointTrend.complexityResults" :key="row.level">
            {{ complexityLabels[row.level] }} {{ percent(row.correct, row.graded + row.blank) }}
            （{{ row.correct }}/{{ row.graded + row.blank }}）
          </span>
        </div>
        <h4>最近八个有记录的周期</h4>
        <ul class="complexity-chart">
          <li v-for="[date, item] in pointTimeline" :key="date">
            <div class="complexity-heading">
              <strong>{{ date }}</strong>
              <span>{{ percent(item.correct, item.assessed) }} · {{ item.correct }}/{{ item.assessed }} 条可判定证据</span>
            </div>
            <div class="complexity-track" aria-hidden="true">
              <span data-outcome="correct" :style="{ width: item.assessed ? percent(item.correct, item.assessed) : '0%' }" />
            </div>
          </li>
        </ul>
        <el-table :data="pointTrend.observations" max-height="360" size="small">
          <el-table-column prop="time" label="考试或练习完成时间" min-width="140" />
          <el-table-column label="来源题" min-width="140">
            <template #default="{ row }">
              <el-button link type="primary" @click="viewQuestion(row.question)">
                第 {{ row.question.questionNo }} 题 {{ row.subquestion }}
              </el-button>
            </template>
          </el-table-column>
          <el-table-column label="表现" min-width="95">
            <template #default="{ row }">{{ outcomeLabels[row.outcome as StudyOutcome] }}</template>
          </el-table-column>
          <el-table-column label="作答依据" min-width="200">
            <template #default="{ row }"><MathText :text="row.basis || '—'" /></template>
          </el-table-column>
        </el-table>
      </section>
      <section v-else class="panel">
        <div class="section-head"><h3>逐题知识点表现</h3></div>
        <p class="muted">所选范围暂无已关联到本地知识点的逐题证据。</p>
      </section>
      <section v-if="subject && histories.length" class="panel study-history">
        <div class="section-head">
          <h3>知识点掌握变化</h3>
          <el-select :model-value="history?.id" aria-label="知识点" @update:model-value="historyId = $event">
            <el-option v-for="item in histories" :key="item.id" :label="item.name" :value="item.id" />
          </el-select>
        </div>
        <template v-if="history">
          <p><strong>{{ history.name }} · {{ history.status }}</strong></p>
          <div class="study-heat" aria-label="六周知识点表现">
            <div v-for="cell in history.weeks" :key="cell.week"
                 :data-outcome="cell.wrong ? 'wrong' : cell.correct ? 'correct' : cell.blank ? 'blank' : 'uncertain'">
              <strong>{{ dateLabel(cell.week) }} 当周</strong>
              <span v-if="cell.correct + cell.wrong + cell.blank + cell.uncertain">
                对 {{ cell.correct }} · 错 {{ cell.wrong }} · 空白 {{ cell.blank }}
                <small>{{ cell.distinctQuestions }} 道不同题 · {{ cell.uncertain }} 题证据不足</small>
              </span>
              <span v-else>暂无作答</span>
            </div>
          </div>
          <article v-for="finding in history.findings" :key="finding.message + finding.evidence.map(item => item.questionId).join(',')">
            <h4>{{ finding.message }}</h4>
            <p>{{ finding.verification }}</p>
            <el-button v-for="item in finding.evidence" :key="item.practiceId + ':' + item.questionId"
                       link type="primary" @click="viewQuestion(item)">{{ item.title }} · 第 {{ item.questionNo }} 题</el-button>
          </article>
          <h4>掌握变化</h4>
          <p v-if="!history.changes.length" class="muted">暂无足够的新题作答证据确认变化。</p>
          <ol v-else>
            <li v-for="(change, index) in history.changes" :key="index">
              {{ change.time.slice(0, 10) }} · {{ change.status }}
              <span v-if="change.daysSinceFirstWrong != null"> · 距首次观察到答错 {{ change.daysSinceFirstWrong }} 天</span>
              <el-button v-for="item in change.evidence" :key="item.practiceId + ':' + item.questionId"
                         link type="primary" @click="viewQuestion(item)">{{ item.title }} · 第 {{ item.questionNo }} 题</el-button>
            </li>
          </ol>
          <details>
            <summary>查看逐题时间线</summary>
            <template v-if="historyReviews.length">
              <h5>复习自查</h5>
              <ul>
                <li v-for="item in historyReviews" :key="item.time + item.question.questionId">
                  {{ item.time.slice(0, 10) }} · {{ item.variant ? '变式练习' : '原题复习' }} · {{ item.correct ? '自查答对' : '自查答错' }}
                  <el-button link type="primary" @click="viewQuestion(item.question)">
                    {{ item.question.title }} · 第 {{ item.question.questionNo }} 题
                  </el-button>
                </li>
              </ul>
            </template>
            <ol>
              <li v-for="item in history.observations" :key="item.question.practiceId + ':' + item.question.questionId">
                {{ item.time.slice(0, 10) }} · {{ outcomeLabels[item.outcome] }}
                <span v-if="item.repeated"> · 再次遇到同题</span>
                <el-button link type="primary" @click="viewQuestion(item.question)">
                  {{ item.question.title }} · 第 {{ item.question.questionNo }} 题
                </el-button>
              </li>
            </ol>
          </details>
        </template>
      </section>
      <section v-if="subject && report.paperMaps?.length" class="panel">
        <h3>本期试卷作答地图</h3>
        <details v-for="paper in report.paperMaps" :key="paper.practiceId">
          <summary>{{ paper.title }} · {{ paper.questions.length }} 题</summary>
          <p v-if="paper.notice" class="muted">{{ paper.notice }}</p>
          <div class="study-map">
            <button v-for="item in paper.questions" :key="item.question.questionId" type="button"
                    :data-outcome="item.outcome" @click="viewQuestion(item.question)">
              {{ item.question.questionNo }} · {{ outcomeLabels[item.outcome] }}
            </button>
          </div>
        </details>
      </section>
      <div class="profile-overview">
        <section class="panel">
          <div class="section-head">
            <h3>本期概况</h3>
            <span class="muted">{{ dateLabel(report.current.from) }}–{{ dateLabel(report.current.to) }} 对照
              {{ dateLabel(report.previous.from) }}–{{ dateLabel(report.previous.to) }}</span>
          </div>
          <dl class="metrics">
            <div><dt>批改记录数</dt><dd>{{ report.current.papers }}</dd><small>上一期 {{ report.previous.papers }}</small></div>
            <div><dt>有逐题结果的试卷</dt><dd>{{ report.current.papersWithResults }}</dd>
              <small>上一期 {{ report.previous.papersWithResults }}</small></div>
            <div><dt>已判定题数</dt><dd>{{ report.current.graded }}</dd><small>上一期 {{ report.previous.graded }}</small></div>
            <div><dt>正确率</dt><dd>{{ percent(report.current.correct, report.current.graded + report.current.blank) }}</dd>
              <small>上一期 {{ percent(report.previous.correct, report.previous.graded + report.previous.blank) }}</small></div>
            <div><dt>错题 / 未作答 / 未判定</dt><dd>{{ report.current.wrong }} / {{ report.current.blank }} / {{ report.current.review }}</dd>
              <small>上一期 {{ report.previous.wrong }} / {{ report.previous.blank }} / {{ report.previous.review }}</small></div>
            <div v-if="report.reviewActivity"><dt>本期复习记录</dt><dd>{{ report.reviewActivity.attempts }}</dd>
              <small>含 {{ report.reviewActivity.variantAttempts }} 次变式练习</small></div>
          </dl>
        </section>

        <section class="latest panel">
          <div class="section-head">
            <h3>最新一次练习</h3>
            <el-tag v-if="report.latest" type="success" effect="light">已批改</el-tag>
          </div>
          <template v-if="report.latest">
            <p><strong>{{ report.latest.title }}</strong> <span class="muted">{{ report.latest.time.slice(0, 10) }}</span></p>
            <p>{{ report.latest.graded }} 题已判定 · 正确率 {{ percent(report.latest.correct, report.latest.graded) }}
              <span v-if="report.latest.priorGraded" class="muted">上次同科 {{ percent(report.latest.priorCorrect, report.latest.priorGraded) }}</span>
            </p>
            <ul v-if="report.latest.improvement.length" class="progress-list">
              <li v-for="item in report.latest.improvement" :key="item">{{ item }}</li>
            </ul>
            <el-button v-if="report.latest.evidence.length" text type="primary"
                       @click="openEvidence('本次练习错题', report.latest.evidence)">查看本次错题</el-button>
          </template>
          <p v-else class="muted">所选周期尚无带逐题结果的试卷。</p>
        </section>
      </div>

      <section class="panel">
        <div class="section-head"><h3>作答行为与能力证据</h3></div>
        <p>本期已有 {{ report.current.papersWithResults }} 份练习可查看。
          确认未作答 {{ report.current.blank }} 题，另有 {{ report.current.review }} 题待定。
          含确认空白的正确率为 {{ percent(report.current.correct, report.current.graded + report.current.blank) }}。</p>
        <h4>本期需要巩固的知识点</h4>
        <ul v-if="weakPoints.length">
          <li v-for="point in weakPoints" :key="point.id">
            {{ point.name }}（答对 {{ point.currentCorrect }} / {{ point.currentCount }}）
            <el-button link type="primary" @click="openEvidence(point.name, point.evidence)">查看错题证据</el-button>
          </li>
        </ul>
        <p v-else class="muted">当前没有足够的错题证据定位本期薄弱点。</p>
        <template v-if="linkedWeakPoints.length">
          <h4>在同一道错题中共同出现的知识点</h4>
          <ul>
            <li v-for="link in linkedWeakPoints" :key="`${link.from.id}:${link.to.id}`">
              {{ link.from.name }} ↔ {{ link.to.name }}
              <el-button link type="primary" @click="openEvidence(link.from.name + ' / ' + link.to.name, link.evidence)">查看同题证据</el-button>
            </li>
          </ul>
        </template>
      </section>

      <div class="analysis-grid">
        <section class="panel">
          <div class="section-head"><h3>错因变化</h3><span class="muted">每 20 道已判定题的错因次数</span></div>
          <div v-if="report.causes.length" class="bars">
            <p class="muted">为便于比较题量不同的周期，将实际错因次数除以答对和答错的总题数，再乘以 20，保留一位小数。括号内是实际错因次数和统计题数。未作答和未判定题单列。</p>
            <div class="legend"><span>所选周期</span><span>上一期</span></div>
            <button v-for="cause in report.causes" :key="cause.name" class="cause" type="button"
                    @click="openEvidence(cause.name + ' · 错题样例', cause.evidence)">
              <strong>{{ cause.name }}</strong>
              <span class="bar-line">
                <span class="track"><span :style="{ width: barWidth(cause.current, report.current.graded) }" /></span>
                <span>{{ causeRate(cause.current, report.current.graded) }}</span>
              </span>
              <span class="bar-line prior">
                <span class="track"><span :style="{ width: barWidth(cause.previous, report.previous.graded) }" /></span>
                <span>{{ causeRate(cause.previous, report.previous.graded) }}</span>
              </span>
            </button>
          </div>
          <p v-else class="muted">这两个时段暂无可统计的错题。</p>
        </section>

        <section class="panel">
          <div class="section-head"><h3>知识点进步</h3></div>
          <div v-for="point in gains" :key="point.id" class="gain">
            <strong>{{ point.name }}</strong> <el-tag size="small" type="success">{{ point.change }}</el-tag>
            <p>此前 {{ point.historicalCorrect }}/{{ point.historicalCount }} → 本期 {{ point.currentCorrect }}/{{ point.currentCount }}</p>
            <el-button v-if="point.evidence.length" link type="primary" @click="openEvidence(point.name, point.evidence)">查看对应错题</el-button>
          </div>
          <p v-if="!gains.length" class="muted">本期还没有可对照的掌握提升。新卷批改后会更新。</p>
          <div v-if="priority" class="priority">
            <strong>优先巩固 · {{ priority.name }}</strong>
            <p>{{ priority.currentCount ? '本期' : '此前' }}
              {{ priority.currentCount || priority.historicalCount }} 题答对
              {{ priority.currentCount ? priority.currentCorrect : priority.historicalCorrect }} 题</p>
            <el-button link type="primary" @click="openEvidence(priority.name, priority.evidence)">查看对应错题</el-button>
          </div>
        </section>
      </div>

      <section v-if="period === 'week'" class="panel" v-loading="planLoading">
        <div class="section-head">
          <h3>接下来一周的学习计划</h3>
          <el-tag v-if="plan?.source === 'ai'" type="success">AI 学习计划</el-tag>
          <el-tag v-else-if="plan?.source === 'fallback'" type="info">按统计生成的建议</el-tag>
        </div>
        <template v-if="plan?.tasks.length">
          <div class="tasks">
            <article v-for="task in plan.tasks" :key="task.tier" class="task">
              <el-tag :type="task.tier === '基础' ? 'warning' : task.tier === '拓展' ? 'info' : 'primary'">{{ task.tier }}</el-tag>
              <h4><MathText :text="task.focus" /></h4>
              <p><MathText :text="task.action" /></p>
              <p v-if="task.basis" class="muted">
                原题错因 · <MathText :text="task.basis.replace(/^\s*错因\s*[：:]\s*/, '')" />
              </p>
              <p class="muted">达标标准 · <MathText :text="task.success" /></p>
              <el-button v-if="task.evidence.length" link type="primary"
                         @click="openEvidence(task.focus + ' · 练习依据', task.evidence)">查看练习依据</el-button>
            </article>
          </div>
        </template>
        <p v-else-if="planLoading || plan?.source === 'pending'" class="muted">正在根据作答统计生成计划…</p>
        <p v-else-if="!planFailed" class="muted">积累到可复盘的错题后，这里会生成有对应题目的练习计划。</p>
        <el-button v-if="canGeneratePlan && !planLoading && plan?.source !== 'insufficient'" link type="primary"
                   @click="loadPlan(filters(), planSignature, true)">生成 AI 计划</el-button>
      </section>

      <section class="panel">
        <div class="section-head"><h3>知识点分层</h3>
          <el-button v-if="tiers.some(tier => report!.points.filter(p => p.tier === tier).length > 5)"
                     link type="primary" @click="showAll = !showAll">{{ showAll ? '收起' : '查看全部' }}</el-button>
        </div>
        <p class="muted">此前取最近 8 道评估题为参照；本期未考到或只有一道题时继续显示此前状态。分层参考已评估题目的难度。</p>
        <div v-for="tier in tiers" :key="tier" class="tier">
          <h4>{{ tier }}</h4>
          <el-table v-if="tierPoints(tier).length" :data="tierPoints(tier)" row-key="id" size="small">
            <el-table-column label="知识点" min-width="160">
              <template #default="{ row }">{{ row.name }} <small class="muted">{{ subjectLabel(row.subject) }}</small></template>
            </el-table-column>
            <el-table-column label="此前 → 当前" min-width="180">
              <template #default="{ row }">{{ row.previousStatus }} → {{ row.currentStatus }}</template>
            </el-table-column>
            <el-table-column label="本期答对" width="100">
              <template #default="{ row }">{{ row.currentCount ? row.currentCorrect + '/' + row.currentCount : '—' }}</template>
            </el-table-column>
            <el-table-column prop="change" label="变化" width="140" />
            <el-table-column label="题目依据" width="105">
              <template #default="{ row }">
                <el-button v-if="row.evidence.length" link type="primary" @click="openEvidence(row.name, row.evidence)">查看错题</el-button>
              </template>
            </el-table-column>
          </el-table>
          <p v-else class="muted">暂无评估记录</p>
        </div>
      </section>
    </template>

    <el-dialog v-model="evidenceVisible" :title="evidenceTitle" width="min(840px, 94vw)" @close="closeEvidence">
      <div class="evidence-options">
        <el-button v-for="entry in evidenceList" :key="entry.practiceId + ':' + entry.questionId" size="small"
                   :type="evidenceSelected?.questionId === entry.questionId ? 'primary' : 'default'"
                   @click="loadEvidence(entry)">{{ entry.title }} · 第 {{ entry.questionNo }} 题</el-button>
      </div>
      <div v-loading="evidenceLoading" class="evidence-detail">
        <template v-if="evidenceSelected">
          <QuestionText :content="evidenceSelected.content || ''" />
          <QuestionFigures v-if="evidenceSelected.figureCount || evidenceSelected.hasCrop"
                           :practice-id="evidenceSelected.practiceId" :question-id="evidenceSelected.questionId"
                           :count="evidenceSelected.figureCount" :has-crop="evidenceSelected.hasCrop" />
          <el-descriptions :column="1" border>
            <el-descriptions-item label="学生作答"><MathText :text="evidenceSelected.studentAnswer || '—'" /></el-descriptions-item>
            <el-descriptions-item label="标准答案"><MathText :text="evidenceSelected.standardAnswer || '—'" /></el-descriptions-item>
            <el-descriptions-item label="错因分析">
              <template v-if="reasonTag(evidenceSelected.errorReason)">
                <el-tag size="small" :type="reasonTagType(evidenceSelected.errorReason)">
                  {{ reasonTag(evidenceSelected.errorReason) }}
                </el-tag>
                <MathText :text="reasonBody(evidenceSelected.errorReason) || '—'" />
              </template>
              <span v-else-if="['与标准答案不符', '所选选项与标准答案不同', '答案错误'].includes((evidenceSelected.errorReason || '').trim().replace(/[。！!]+$/, ''))">该题尚无具体错因分析，重新批改后可查看。</span>
              <MathText v-else :text="evidenceSelected.errorReason || '—'" />
            </el-descriptions-item>
          </el-descriptions>
        </template>
        <el-empty v-else-if="evidenceFailed" description="这道题的记录暂不可用" />
      </div>
    </el-dialog>
  </section>
</template>

<style scoped>
.accuracy-figure { margin: 12px 0 20px; }
.accuracy-figure figcaption { font-weight: 600; margin-bottom: 10px; }
.accuracy-chart { display: grid; grid-template-columns: auto minmax(0, 1fr); gap: 10px; }
.accuracy-axis { display: flex; flex-direction: column; justify-content: space-between; height: 132px; margin-top: 30px; font-size: 12px; color: var(--el-text-color-secondary); }
.accuracy-columns { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); margin: 0; padding: 0; list-style: none; }
.accuracy-columns li { display: grid; grid-template-rows: 30px 132px auto auto; text-align: center; min-width: 0; }
.accuracy-plot { display: flex; align-items: flex-end; justify-content: center; border-block: 1px solid var(--el-border-color-light); background: linear-gradient(var(--el-border-color-light), var(--el-border-color-light)) center / 100% 1px no-repeat; }
.accuracy-column { width: min(48px, 55%); background: #30715b; border-radius: 4px 4px 0 0; }
.accuracy-column.zero-rate { min-height: 2px; }
.accuracy-columns li > span { margin-top: 6px; }
.complexity-chart { list-style: none; padding: 0; display: grid; gap: 16px; }
.complexity-heading, .complexity-counts { display: flex; justify-content: space-between; gap: 8px 16px; flex-wrap: wrap; }
.complexity-counts { justify-content: flex-start; font-size: 0.875rem; }
.complexity-counts i { display: inline-block; width: 0.65em; height: 0.65em; margin-right: 5px; border-radius: 2px; }
.complexity-track { display: flex; height: 12px; margin: 6px 0; overflow: hidden; border-radius: 999px; background: #ebf0ee; }
.complexity-chart [data-outcome="correct"] { background: #30715b; }
.complexity-chart [data-outcome="wrong"] { background: #c65a4d; }
.complexity-chart [data-outcome="blank"] { background: #b77d25; }
.complexity-chart [data-outcome="review"] { background: #788491; }
.complexity-advice { padding: 12px 16px; border-radius: 8px; background: #edf4ef; }
.complexity-advice p { margin: 5px 0; }
.mastery-trend { font-weight: 600; }
.mastery-trend[data-trend="↑"] { color: #30715b; }
.mastery-trend[data-trend="↓"] { color: #c65a4d; }
.mastery-trend[data-trend="→"] { color: var(--el-text-color-secondary); }
.panel :deep(.el-tag + .el-tag) { margin-left: 4px; }
.profile { display: grid; gap: 16px; padding: 18px; }
.profile.role-workspace { padding: 0; gap: 18px; }
.role-workspace .profile-header { background: #fff; border: 1px solid #e0e8e1; border-radius: 14px; padding: 14px 18px; }
.role-workspace .filters .el-button + .el-button { margin-left: 0; }
.role-workspace .panel { border-radius: 14px; padding: clamp(14px, 2vw, 24px); }
.profile-overview { display: grid; gap: 16px; }
.role-workspace .profile-overview { gap: 18px; }
.role-workspace .latest { border-left: 1px solid var(--el-border-color-light); }
.role-workspace .metrics div { background: #eef5ef; border-radius: 10px; }
.role-workspace .metrics dd { color: #245642; }
.role-workspace .section-head h3 { font-size: 18px; }
.profile-header, .section-head, .filters, .legend, .evidence-options { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.profile-header, .section-head { justify-content: space-between; }
.profile-header h2, .section-head h3, h4 { margin: 0; }
.filters .el-select { width: 145px; }
.panel { background: var(--el-bg-color); border: 1px solid var(--el-border-color-light); border-radius: 10px; padding: 18px; min-width: 0; }
.latest { border-left: 4px solid #427e74; }
.muted, small { color: var(--el-text-color-secondary); }
.progress-list { color: #206457; padding-left: 20px; }
.metrics { display: grid; grid-template-columns: repeat(auto-fit, minmax(145px, 1fr)); gap: 12px; margin-bottom: 0; }
.metrics div { background: #f4f7fa; padding: 12px; border-radius: 7px; }
.metrics dd { margin: 5px 0; font-size: 22px; font-weight: 650; }
.analysis-grid { display: grid; grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr); gap: 16px; }
.legend { margin-top: 10px; font-size: 13px; }
.legend span::before { content: ''; display: inline-block; margin-right: 5px; width: 10px; height: 10px; background: #347a72; }
.legend span + span::before { background: #94a7bf; }
.cause { display: grid; width: 100%; gap: 5px; margin-top: 8px; padding: 9px 5px; background: transparent; border: 0; border-radius: 4px; text-align: left; color: inherit; cursor: pointer; }
.cause:hover, .cause:focus-visible { background: #f0f6f5; }
.bar-line { display: grid; grid-template-columns: minmax(0, 1fr) minmax(105px, 12em); gap: 8px; align-items: center; font-size: 12px; font-variant-numeric: tabular-nums; }
.track { display: block; height: 8px; border-radius: 4px; background: #edf1f5; }
.track span { display: block; height: 100%; border-radius: inherit; background: #347a72; }
.prior .track span { background: #94a7bf; }
.gain, .tier { margin-top: 14px; }
.gain p, .priority p { margin: 5px 0; }
.priority { background: #f9f3e8; padding: 12px; margin-top: 16px; border-radius: 6px; }
.tasks { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); margin-top: 12px; gap: 12px; }
.task { border: 1px solid var(--el-border-color-lighter); border-radius: 7px; padding: 12px; }
.task h4 { margin-top: 7px; }
.evidence-options { margin-bottom: 12px; }
.evidence-options :deep(.el-button + .el-button) { margin-left: 0; }
.evidence-detail { min-height: 120px; }
@media (max-width: 900px) { .analysis-grid { grid-template-columns: 1fr; } }
 .study-heat, .study-map { display: grid; grid-template-columns: repeat(auto-fit, minmax(112px, 1fr)); gap: 8px; margin: 12px 0; }
.study-heat > div, .study-map > button { border: 1px solid #d9e2dd; border-radius: 8px; padding: 8px; background: #f2f5f4; color: #203631; }
.study-heat span, .study-heat small { display: block; }
.study-heat [data-outcome="correct"], .study-map [data-outcome="correct"] { background: #e5f3ea; }
.study-heat [data-outcome="wrong"], .study-map [data-outcome="wrong"] { background: #fae9e6; }
.study-heat [data-outcome="blank"], .study-map [data-outcome="blank"] { background: #fff3da; }
.study-map > button, .study-history summary { cursor: pointer; }
</style>
