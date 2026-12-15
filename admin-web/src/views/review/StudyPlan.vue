<script setup lang="ts">
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import { computed, onActivated, onDeactivated, ref, watch } from 'vue'
import { Calendar, Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/modules/user'
import { usePermissionStore } from '@/stores/permission'
import { practiceSubjects } from '@/api/practiceSubjects'
import { mistakeFinalReview, mistakeReviewPlan, mistakeReviewStats, submitMistakeReview } from '@/api/exam'
import type { BoardRow, FinalReview, FinalReviewItem, PlanRecord, ReviewOutcome, ReviewPlan,
  ReviewStage, ReviewStateResult, ReviewStats } from '@/api/exam'
import QuestionText from '@/components/QuestionText.vue'
import QuestionFigures from '@/components/QuestionFigures.vue'
import MathText from '@/components/MathText.vue'
import { STAGE_LABELS, actionForStage, correctedFor, formatDate, formatTime, nextStageLabel,
  stageShort, stateLabel, stateTagType } from './mistakeReview'
import { allBoardRows, estimatedMinutes, groupMistakes, migrateLocalProgress, monthEnd, needsMigration,
  offset, readPlanCache, today, writePlanCache } from './studyPlan'
import { variation } from './localVariants'

/** 服务端周计划的槽位展开后的一次复习：某天、某个阶段、某道错题。 */
interface ReviewEntry {
  id: string
  date: string
  stage: ReviewStage
  record: PlanRecord
  minutes: number
  done: boolean
}

const user = useUserStore()
const permissions = usePermissionStore()
const account = computed(() => user.userInfo?.id == null ? '' : String(user.userInfo.id))
const ownStudent = computed(() => (user.userInfo?.role ?? user.userInfo?.userType) === 'STUDENT')
const canPractice = computed(() => !permissions.effective.readOnlyPages.includes('/review'))
const labels: Record<string, string> = practiceSubjects
const tab = ref('plan')
const day = ref(today())
const limit = ref(15)
const busy = ref(false)
const failed = ref(false)
const offline = ref(false)
const truncated = ref(false)
const migration = ref('')
const plan = ref<ReviewPlan>()
/** 月末回归：已修正错题固定在自然月最后一天回顾，单独取一次计划，月末不在本周时也有入口。 */
const monthly = ref<ReviewPlan>()
const stats = ref<ReviewStats>()
const finals = ref<FinalReview>()
const rows = ref<BoardRow[]>([])
/** 错题状态是否取到：取不到时不做迁移，避免把无法匹配的旧记录误判成已迁移。 */
const boardLoaded = ref(false)
/** 本次会话里刚提交的槽位（错题 + 日期 + 阶段），服务端返回前先本地打勾，避免重复提示待做。 */
const doneToday = ref(new Set<string>())
const rangeSubject = ref('')
const rangePoints = ref<string[]>([])
const checklist = ref<FinalReviewItem[]>()
let request = 0
let active = false
let migrating = false

const rowByQuestion = computed(() => new Map(rows.value.map(row => [row.questionId, row])))
const weekText = computed(() => plan.value?.weekStart ? `${formatDate(plan.value.weekStart)} 起的一周` : '本周')

/** 槽位唯一键：错题 + 日期 + 阶段，与后端完成判定口径一致。 */
function slotKey(record: PlanRecord, date: string, stage: ReviewStage) {
  return `${date || '—'}:${record.mistakeId}:${stage}`
}

/**
 * 槽位按日期聚合成「今天 / 未来 7 天」：数据来自服务端计划，离线时来自缓存。
 * 是否完成只看该槽位自己的 done，不再用 lastReviewAt 是否落在今天来判断整条错题，
 * 否则同一天早/中/晚三条槽位会一起变成已完成。
 */
const entries = computed<ReviewEntry[]>(() => (plan.value?.records ?? []).flatMap(record =>
  (record.slots ?? []).map(slot => {
    const date = slot.date || ''
    const id = slotKey(record, date, slot.stage)
    return {
      id,
      date,
      stage: slot.stage,
      record,
      minutes: estimatedMinutes(rowByQuestion.value.get(record.questionId)),
      done: Boolean(slot.done) || doneToday.value.has(id)
    }
  })))

/** 月末回归日期：自然月最后一天，与后端 monthEndInWeek 的口径一致。 */
const monthEndDate = computed(() => monthEnd(day.value))
/**
 * 月末回归单独成块：月末落在本周时这些槽位已由周计划展示，这里按「日期 + 错题 + 阶段」去重，
 * 月末不在本周时则只有这块入口，学生不必等到月末那一周才看得到回归任务。
 */
const monthlyEntries = computed<ReviewEntry[]>(() => {
  const shown = new Set(entries.value.map(entry => entry.id))
  const list: ReviewEntry[] = []
  for (const record of monthly.value?.records ?? []) {
    for (const slot of record.slots ?? []) {
      if (slot.stage !== 'monthly') continue
      const date = slot.date || ''
      const id = slotKey(record, date, slot.stage)
      if (shown.has(id)) continue
      list.push({ id, date, stage: slot.stage, record,
        minutes: estimatedMinutes(rowByQuestion.value.get(record.questionId)),
        done: Boolean(slot.done) || doneToday.value.has(id) })
    }
  }
  return list
})
const monthlyDone = computed(() => monthlyEntries.value.filter(entry => entry.done).length)

/** 按每日时间预算切分：超出预算的条目顺延，与原信息结构一致。 */
function byBudget(list: ReviewEntry[]) {
  let used = 0
  let queued = 0
  const tasks: ReviewEntry[] = []
  for (const entry of list) {
    if (used > 0 && used + entry.minutes > limit.value) { queued++; continue }
    used += entry.minutes
    tasks.push(entry)
  }
  return { tasks, used, queued }
}

const todayEntries = computed(() => entries.value.filter(entry => entry.date === day.value))
const todayDone = computed(() => todayEntries.value.filter(entry => entry.done))
const todayPlan = computed(() => byBudget(todayEntries.value.filter(entry => !entry.done)))
/** 未来 7 天同样按槽位统计：待做与已完成分开算，已完成不占当天时间预算。 */
const upcoming = computed(() => Array.from({ length: 7 }, (_, index) => {
  const date = offset(day.value, index + 1)
  const ofDay = entries.value.filter(entry => entry.date === date)
  const planned = byBudget(ofDay.filter(entry => !entry.done))
  return { date, names: planned.tasks.map(entryName), used: planned.used, queued: planned.queued,
    done: ofDay.filter(entry => entry.done).length }
}))

/** 已掌握：服务端状态为已修正或休眠的错题，按知识点分组。 */
const mastered = computed(() => groupMistakes(rows.value.filter(row =>
  row.state === 'fixed' || row.state === 'dormant')).topics)
const examRecords = computed(() => finals.value?.records ?? [])
const examSubjects = computed(() => [...new Set(examRecords.value.map(item => item.subject).filter(Boolean))])
const examPoints = computed(() => [...new Set(examRecords.value
  .map(item => item.knowledgePointName).filter((name): name is string => Boolean(name?.trim())))])

function entryName(entry: ReviewEntry) {
  const point = entry.record.knowledgePointName?.trim()
  return point || `第 ${entry.record.questionNo || '—'} 题`
}

function subjectLabel(subject?: string | null) {
  if (!subject) return '未标注学科'
  return labels[subject] || subject
}

async function load() {
  const current = ++request
  const id = account.value
  if (!id) return
  day.value = today()
  busy.value = true
  failed.value = false
  offline.value = false
  const [planResult, monthlyResult, statsResult, finalResult, boardResult] = await Promise.allSettled([
    mistakeReviewPlan({ studentId: id, week: day.value }),
    mistakeReviewPlan({ studentId: id, week: monthEnd(day.value) }),
    mistakeReviewStats({ studentId: id }),
    mistakeFinalReview({ studentId: id }),
    allBoardRows(id, () => current === request)
  ])
  if (current !== request) return
  if (planResult.status === 'fulfilled') {
    plan.value = planResult.value.data
    writePlanCache(id, plan.value)
  } else {
    failed.value = true
    const cached = readPlanCache(id)
    if (cached) {
      plan.value = cached
      offline.value = true
    }
  }
  monthly.value = monthlyResult.status === 'fulfilled' ? monthlyResult.value.data : undefined
  stats.value = statsResult.status === 'fulfilled' ? statsResult.value.data : undefined
  finals.value = finalResult.status === 'fulfilled' ? finalResult.value.data : undefined
  if (boardResult.status === 'fulfilled') {
    rows.value = boardResult.value.rows
    truncated.value = boardResult.value.truncated
    boardLoaded.value = true
  } else {
    boardLoaded.value = false
  }
  busy.value = false
  void migrateLegacy(id)
}

/** 旧进度迁移：只对本人学生账号执行，成功后写标记键，失败保留本地数据等下次重试。 */
async function migrateLegacy(id: string) {
  if (!ownStudent.value || migrating || !boardLoaded.value || !needsMigration(id)) return
  migrating = true
  try {
    const migrated = await migrateLocalProgress(id, rows.value)
    if (account.value !== id) return
    if (migrated.uploaded) {
      migration.value = `已迁移 ${migrated.uploaded} 个知识点的复习记录到账号`
        + (migrated.skipped ? `，跳过 ${migrated.skipped} 个无法匹配当前错题的知识点。` : '。')
    } else if (migrated.failed) {
      migration.value = `旧进度迁移失败（${migrated.failed} 个知识点未上报），本地记录已保留，下次进入会重试。`
    } else if (migrated.skipped) {
      migration.value = `本地旧进度中的 ${migrated.skipped} 个知识点已无法匹配当前错题，未上报。`
    } else {
      migration.value = '本地没有可迁移的复习记录。'
    }
  } catch {
    migration.value = '旧进度迁移失败，本地记录已保留，下次进入会重试。'
  } finally {
    migrating = false
  }
}

/** 复习弹层：变式题走本地生成，其余阶段展示原题并遮住答案。 */
const reviewing = ref<ReviewEntry>()
const reviewOpen = ref(false)
const result = ref<ReviewStateResult>()
const saving = ref(false)
const answer = ref('')
const submitted = ref<boolean>()
const usedVariants = ref(new Set<string>())
const original = computed(() => reviewing.value ? rowByQuestion.value.get(reviewing.value.record.questionId) : undefined)
/** 后端 write_numbers_as_strings 会把 figureCount 下发成字符串，"0" 在模板里是真值，先归一成数字。 */
const originalFigureCount = computed(() => Number(original.value?.figureCount) || 0)
const stage = computed<ReviewStage>(() => reviewing.value?.stage ?? 'w1_morning')
const action = computed(() => actionForStage(stage.value))
const exercise = computed(() => {
  const entry = reviewing.value
  if (!entry || action.value !== 'variant' || !/math|数学/i.test(entry.record.subject ?? '')) return undefined
  const point = entry.record.knowledgePointName?.trim()
  if (!point) return undefined
  return variation(point, new Set([...usedVariants.value, original.value?.content ?? '']))
})
/** 提交后 usedVariants 变化会立刻换新题，展示仍用刚作答的那道，参考答案才不会和题干错位。 */
const answeredExercise = ref<ReturnType<typeof variation>>()
const shownExercise = computed(() => answeredExercise.value ?? exercise.value)
const actionHint = computed(() => {
  switch (action.value) {
    case 'variant': return '同类题练习：独立完成下面这道题，提交后按答案判定结果。'
    case 'acceptance': return '第四周验收：独立完成原题后，按实际表现选择结果。'
    case 'monthly_recap': return '月末回归：答案已遮住，独立完成后再选择结果，答对即进入休眠。'
    default: return '原题自测：答案已遮住，先口述错因和正确思路，再按实际表现选择。'
  }
})

function openReview(entry: ReviewEntry) {
  if (!canPractice.value) return
  reviewing.value = entry
  result.value = undefined
  submitted.value = undefined
  answeredExercise.value = undefined
  answer.value = ''
  reviewOpen.value = true
}

/** 服务端有数据时以服务端为准：本次结果只给这一个槽位打勾，统计随后刷新。 */
function applyResult(entry: ReviewEntry, next: ReviewStateResult) {
  doneToday.value = new Set(doneToday.value).add(entry.id)
  const row = rows.value.find(item => item.mistakeId === String(entry.record.mistakeId))
  if (row) {
    row.state = next.state
    row.lastReviewAt = next.lastReviewAt
    row.relapseCount = next.relapseCount
  }
}

async function refreshSummary() {
  const id = account.value
  if (!id) return
  const [statsResult, finalResult] = await Promise.allSettled([
    mistakeReviewStats({ studentId: id }),
    mistakeFinalReview({ studentId: id })
  ])
  if (statsResult.status === 'fulfilled') stats.value = statsResult.value.data
  if (finalResult.status === 'fulfilled') finals.value = finalResult.value.data
}

async function submit(outcome: ReviewOutcome) {
  const entry = reviewing.value
  const id = account.value
  if (!entry || !id || saving.value) return
  saving.value = true
  try {
    const { data } = await submitMistakeReview({ mistakeId: entry.record.mistakeId, stage: entry.stage,
      action: actionForStage(entry.stage), result: outcome, corrected: correctedFor(outcome) })
    result.value = data
    applyResult(entry, data)
    if (data.repeated) {
      ElMessage.warning('今天这一阶段已提交过，本次不重复记录、不重复推进状态。')
    } else {
      ElMessage.success(`已记录：${stateLabel(data.state)}，下一次复习：${nextStageLabel(data.nextStage)}`)
    }
    void refreshSummary()
  } catch { /* 请求层已提示失败原因 */ } finally {
    saving.value = false
  }
}

/** 变式题提交：答对记「顺畅」，答错记「答错」，两者都对应是否答对。 */
function submitVariant() {
  const current = exercise.value
  const input = answer.value.normalize('NFKC').trim().replace(/−/g, '-')
  if (!current || !/^[+-]?\d+$/.test(input)) return
  answeredExercise.value = current
  submitted.value = Number(input) === current.answer
  usedVariants.value = new Set(usedVariants.value).add(current.signature)
  void submit(submitted.value ? 'smooth' : 'wrong')
}

/** 考前清单按学科与知识点过滤；顺序沿用服务端的「未修正优先、复发次数降序」。 */
function buildChecklist() {
  const selected = new Set(rangePoints.value)
  checklist.value = examRecords.value.filter(item =>
    (!rangeSubject.value || item.subject === rangeSubject.value)
    && (!selected.size || (item.knowledgePointName != null && selected.has(item.knowledgePointName))))
}

function originalLink(item: FinalReviewItem) {
  const row = rowByQuestion.value.get(item.questionId)
  return { name: 'ExamResult', query: { practiceId: row?.practiceId ?? '', questionId: item.questionId } }
}

watch([rangeSubject, rangePoints], () => { checklist.value = undefined })
onActivated(() => { active = true; void load() })
onDeactivated(() => { active = false; request++; reviewOpen.value = false })
watch(account, () => {
  reviewOpen.value = false
  plan.value = undefined
  monthly.value = undefined
  stats.value = undefined
  finals.value = undefined
  rows.value = []
  checklist.value = undefined
  migration.value = ''
  doneToday.value = new Set()
  if (active) void load()
})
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
        <div class="plan-grid">
          <el-card shadow="never" class="today-card">
            <template #header>
              <div class="study-header">
                <div><h2>今日任务</h2><time :datetime="day">{{ weekText }} · {{ day }}</time></div>
                <label>每日预计用时
                  <el-select v-model="limit" style="width:110px" aria-label="每日预计用时">
                    <el-option v-for="amount in [10, 15, 20]" :key="amount" :label="`${amount} 分钟`" :value="amount" />
                  </el-select>
                </label>
              </div>
            </template>
            <div class="study-metrics">
              <div><strong>{{ todayPlan.used }}<small> / {{ limit }} 分钟</small></strong><span>预计用时</span></div>
              <div><strong>{{ todayPlan.tasks.length }}</strong><span>待做任务</span></div>
              <div><strong>{{ todayDone.length }}</strong><span>已完成</span></div>
            </div>
            <p v-if="todayPlan.queued">另有 {{ todayPlan.queued }} 项到期任务顺延，之后优先安排。</p>
            <el-empty v-if="!todayPlan.tasks.length && !todayDone.length && !busy" description="今天没有待复习任务" />
            <div v-for="entry in todayPlan.tasks" :key="entry.id" class="study-row">
              <div class="row-main">
                <strong>{{ entryName(entry) }}</strong>
                <p>{{ subjectLabel(entry.record.subject) }} · {{ STAGE_LABELS[entry.stage] }} · {{ entry.minutes }} 分钟
                  <span v-if="entry.record.state === 'fixed'"> · 月度抽查</span></p>
              </div>
              <div class="row-tags">
                <el-tag size="small" effect="plain">{{ stageShort(entry.stage) }}</el-tag>
                <el-tag size="small" :type="stateTagType(entry.record.state)">{{ stateLabel(entry.record.state) }}</el-tag>
                <el-button v-if="canPractice" type="primary" plain @click="openReview(entry)">开始复习</el-button>
              </div>
            </div>
            <!-- 已完成按槽位展示：同一天早/中/晚各自打勾，提交其中一条不会连带另外两条。 -->
            <div v-for="entry in todayDone" :key="entry.id" class="study-row">
              <span>✓ {{ entryName(entry) }} · {{ stageShort(entry.stage) }}</span>
              <el-tag type="success">今日已完成</el-tag>
            </div>
          </el-card>
          <el-card shadow="never" class="upcoming-card">
            <template #header>
              <h2><el-icon><Calendar /></el-icon>未来 7 天</h2>
              <p>作答结果会调整后续安排。</p>
            </template>
            <div v-for="entry in upcoming" :key="entry.date" class="study-row">
              <div class="row-main">
                <time :datetime="entry.date">{{ entry.date }}</time>
                <p>{{ entry.names.join('、') || '暂无计划' }}</p>
              </div>
              <span>{{ entry.used }} 分钟<span v-if="entry.done"> · 已完成 {{ entry.done }} 项</span><span v-if="entry.queued"> · {{ entry.queued }} 项顺延</span></span>
            </div>
          </el-card>
        </div>
        <el-card v-if="monthlyEntries.length" class="monthly-card" shadow="never">
          <template #header>
            <div class="study-header">
              <div>
                <h2>月末回归</h2>
                <time :datetime="monthEndDate">{{ monthEndDate }} · 已修正错题每月回顾一次</time>
              </div>
              <span class="summary">{{ monthlyDone }} / {{ monthlyEntries.length }} 已完成</span>
            </div>
          </template>
          <div v-for="entry in monthlyEntries" :key="entry.id" class="study-row">
            <div class="row-main">
              <strong>{{ entryName(entry) }}</strong>
              <p>{{ subjectLabel(entry.record.subject) }} · 月末回归 · {{ entry.minutes }} 分钟</p>
            </div>
            <div class="row-tags">
              <el-tag size="small" :type="stateTagType(entry.record.state)">{{ stateLabel(entry.record.state) }}</el-tag>
              <el-tag v-if="entry.done" type="success">已完成</el-tag>
              <el-button v-else-if="canPractice" type="primary" plain @click="openReview(entry)">开始回归</el-button>
            </div>
          </div>
        </el-card>
        <el-card v-if="stats" class="stats-card" shadow="never">
          <template #header><h2>月度统计 · {{ stats.month || '本月' }}</h2></template>
          <div class="study-metrics four">
            <div><strong>{{ stats.total }}</strong><span>当月新收集</span></div>
            <div><strong>{{ stats.fixed }}</strong><span>当月已修正</span></div>
            <div><strong>{{ stats.relapse }}</strong><span>当月复发</span></div>
            <div><strong>{{ stats.dormant }}</strong><span>当月休眠</span></div>
          </div>
        </el-card>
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
.study-plan h2 { margin: 0; font-size: 18px; }
.plan-grid { display: grid; grid-template-columns: minmax(0, 1.55fr) minmax(0, 1fr); align-items: start; gap: 18px; }
.study-header, .study-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px 16px; }
.study-header label { display: flex; flex-wrap: wrap; gap: 7px; align-items: center; color: var(--el-text-color-secondary); }
.study-header time { display: block; margin-top: 5px; color: var(--el-text-color-secondary); }
.study-row p, .upcoming-card p, .summary { margin: 5px 0 0; color: var(--el-text-color-secondary); line-height: 1.6; font-size: 13px; }
.study-row { padding: 12px 0; border-top: 1px solid var(--el-border-color-lighter); overflow-wrap: anywhere; }
.row-main { min-width: 0; }
.row-tags { display: inline-flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.upcoming-card h2 { display: flex; align-items: center; gap: 8px; }
.upcoming-card :deep(.el-card__body) { padding-block: 0; }
.upcoming-card .study-row:first-child { border-top: 0; }
.upcoming-card time { font-weight: 650; font-variant-numeric: tabular-nums; }
.study-metrics { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; }
.study-metrics.four { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.study-metrics > div { padding: clamp(8px, 1.4vw, 16px); background: #eef5ef; border-radius: 10px; }
.study-metrics strong, .study-metrics span { display: block; }
.study-metrics strong { color: #245642; font-size: clamp(20px, 2.4vw, 30px); }
.study-metrics small { font-size: 12px; font-weight: 500; }
.study-metrics span { margin-top: 3px; color: var(--el-text-color-secondary); font-size: 13px; }
.stats-card { margin-top: 18px; }
.monthly-card { margin-top: 18px; }
.standard-solution { color: #185750; background: #edf8f7; padding: 8px 12px 8px 34px; margin: 0; }
.review-actions { margin-top: 14px; }
@media (max-width: 960px) {
  .plan-grid { grid-template-columns: minmax(0, 1fr); }
  .study-metrics.four { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 600px) { .study-plan :deep(.el-tabs__item) { padding-inline: 9px; } }
</style>
