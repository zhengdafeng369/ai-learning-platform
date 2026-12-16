import { computed, onActivated, onDeactivated, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/modules/user'
import { usePermissionStore } from '@/stores/permission'
import { practiceSubjects } from '@/api/practiceSubjects'
import { mistakeFinalReview, mistakeReviewPlan, mistakeReviewStats, submitMistakeReview } from '@/api/exam'
import type { BoardRow, FinalReview, FinalReviewItem, PlanRecord, ReviewOutcome, ReviewPlan,
  ReviewStage, ReviewStateResult, ReviewStats } from '@/api/exam'
import { actionForStage, correctedFor, formatDate, nextStageLabel, stateLabel } from './mistakeReview'
import { allBoardRows, estimatedMinutes, groupMistakes, migrateLocalProgress, monthEnd, needsMigration,
  offset, readPlanCache, today, writePlanCache } from './studyPlan'
import { variation } from './localVariants'

/** 服务端周计划的槽位展开后的一次复习：某天、某个阶段、某道错题。 */
export interface ReviewEntry {
  id: string
  date: string
  stage: ReviewStage
  record: PlanRecord
  minutes: number
  done: boolean
}

const labels: Record<string, string> = practiceSubjects

export function entryName(entry: ReviewEntry) {
  const point = entry.record.knowledgePointName?.trim()
  return point || `第 ${entry.record.questionNo || '—'} 题`
}

export function subjectLabel(subject?: string | null) {
  if (!subject) return '未标注学科'
  return labels[subject] || subject
}

/** 学习计划页的数据装配与复习提交：模板只负责展示，判定口径全部留在这里。 */
export function useStudyPlan() {
  const user = useUserStore()
  const permissions = usePermissionStore()
  const account = computed(() => user.userInfo?.id == null ? '' : String(user.userInfo.id))
  const ownStudent = computed(() => (user.userInfo?.role ?? user.userInfo?.userType) === 'STUDENT')
  const canPractice = computed(() => !permissions.effective.readOnlyPages.includes('/review'))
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

  return {
    account, canPractice, tab, day, limit, busy, failed, offline, truncated, migration,
    stats, rows, rowByQuestion, weekText, monthEndDate, monthlyEntries, monthlyDone,
    todayPlan, todayDone, upcoming, mastered, examRecords, examSubjects, examPoints, checklist,
    rangeSubject, rangePoints, load, reviewing, reviewOpen, result, saving, answer, submitted,
    original, originalFigureCount, shownExercise, actionHint, openReview, submit, submitVariant,
    buildChecklist, originalLink
  }
}
