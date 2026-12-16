/**
 * 学习计划页的组合式函数模块。
 *
 * 职责：把服务端周计划、月末回归计划与错题状态装配成「今天 + 未来 7 天」的复习任务，
 * 并处理复习提交、变式题判定、考前清单过滤与本地旧进度迁移。
 * 依赖接口：@/api/exam 的 mistakeReviewPlan / mistakeReviewStats / mistakeFinalReview /
 * submitMistakeReview；错题看板数据由 ./studyPlan 的 allBoardRows 汇总。
 * 生命周期：onActivated 进入页面时加载、onDeactivated 关闭复习弹层并使在途请求作废；
 * 本模块不建定时器，但页面未激活时会丢弃回包，避免回到页面看到过期数据。
 */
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
  /** 槽位唯一键，格式为「日期:错题ID:阶段」，与后端完成判定口径一致。 */
  id: string
  /** 计划日期，ISO 日期字符串；后端未给时为「—」。 */
  date: string
  /** 复习阶段，如 w1_morning / monthly 等，取值见 ReviewStage。 */
  stage: ReviewStage
  /** 该槽位所属的错题记录，含知识点、题号与学科。 */
  record: PlanRecord
  /** 预计耗时（分钟），由错题对应的题量估算。 */
  minutes: number
  /** 该槽位是否已完成：服务端 done 或本次会话内刚提交。 */
  done: boolean
}

const labels: Record<string, string> = practiceSubjects

/**
 * 复习条目的显示名：优先用知识点名，缺失时退回题号。
 * @param entry 展开后的复习槽位。
 * @returns 可直接展示的名称，知识点与题号都缺失时为「第 — 题」。
 */
export function entryName(entry: ReviewEntry) {
  const point = entry.record.knowledgePointName?.trim()
  return point || `第 ${entry.record.questionNo || '—'} 题`
}

/**
 * 学科代码转中文名。
 * @param subject 学科代码；空值返回「未标注学科」，未知代码原样返回。
 */
export function subjectLabel(subject?: string | null) {
  if (!subject) return '未标注学科'
  return labels[subject] || subject
}

/**
 * 学习计划页的数据装配与复习提交：模板只负责展示，判定口径全部留在这里。
 * 副作用：进入 / 切换账号时拉取周计划、月末计划、统计、考前清单与错题看板；
 * 提交复习会写服务端并刷新统计；离开页面时关闭弹层并使在途请求作废。
 * @returns 模板所需的计划视图、复习弹层状态与提交方法（成员含义见各自声明处）。
 */
export function useStudyPlan() {
  const user = useUserStore()
  const permissions = usePermissionStore()
  /** 当前登录账号 ID 字符串形式，空串表示未登录（此时不请求）。 */
  const account = computed(() => user.userInfo?.id == null ? '' : String(user.userInfo.id))
  /** 是否为本人学生账号：旧进度迁移只对本人执行。 */
  const ownStudent = computed(() => (user.userInfo?.role ?? user.userInfo?.userType) === 'STUDENT')
  /** 是否有复习操作权限：/review 处于只读页时为 false，只能查看计划。 */
  const canPractice = computed(() => !permissions.effective.readOnlyPages.includes('/review'))
  /** 当前页签，plan 为周计划、其余由模板决定。 */
  const tab = ref('plan')
  /** 选中查看的日期，默认今天。 */
  const day = ref(today())
  /** 每日时间预算（分钟），超出预算的任务顺延到后面。 */
  const limit = ref(15)
  /** 首屏 / 手动刷新是否进行中。 */
  const busy = ref(false)
  /** 本次加载是否失败（失败时展示重试入口）。 */
  const failed = ref(false)
  /** 是否处于离线缓存模式：接口失败但读到了本地缓存。 */
  const offline = ref(false)
  /** 错题看板数据是否被服务端截断（只加载了部分错题）。 */
  const truncated = ref(false)
  /** 旧进度迁移结果文案，空串表示无提示。 */
  const migration = ref('')
  /** 本周复习计划。 */
  const plan = ref<ReviewPlan>()
  /** 月末回归：已修正错题固定在自然月最后一天回顾，单独取一次计划，月末不在本周时也有入口。 */
  const monthly = ref<ReviewPlan>()
  /** 复习统计汇总。 */
  const stats = ref<ReviewStats>()
  /** 考前清单（已修正错题列表）。 */
  const finals = ref<FinalReview>()
  /** 错题看板行，用于取题面、学科与知识点。 */
  const rows = ref<BoardRow[]>([])
  /** 错题状态是否取到：取不到时不做迁移，避免把无法匹配的旧记录误判成已迁移。 */
  const boardLoaded = ref(false)
  /** 本次会话里刚提交的槽位（错题 + 日期 + 阶段），服务端返回前先本地打勾，避免重复提示待做。 */
  const doneToday = ref(new Set<string>())
  /** 考前提纲的学科筛选，空串表示不限。 */
  const rangeSubject = ref('')
  /** 考前提纲的知识点筛选，空数组表示不限。 */
  const rangePoints = ref<string[]>([])
  /** 按学科与知识点过滤后的考前清单。 */
  const checklist = ref<FinalReviewItem[]>()
  let request = 0
  let active = false
  let migrating = false

  /** questionId 到看板行的索引，用于按槽位取题面与耗时估算。 */
  const rowByQuestion = computed(() => new Map(rows.value.map(row => [row.questionId, row])))
  /** 周计划的时间段文案，如「3 月 4 日 起的一周」。 */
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
  /** 月末回归已完成条数。 */
  const monthlyDone = computed(() => monthlyEntries.value.filter(entry => entry.done).length)

  /**
   * 按每日时间预算切分：超出预算的条目顺延，与原信息结构一致。
   * @returns tasks 为预算内的条目，used 为已用分钟数，queued 为顺延条数。
   */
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

  /** 选中日期当天的全部槽位。 */
  const todayEntries = computed(() => entries.value.filter(entry => entry.date === day.value))
  /** 选中日期已完成的槽位。 */
  const todayDone = computed(() => todayEntries.value.filter(entry => entry.done))
  /** 选中日期待做槽位按时间预算切分后的结果。 */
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
  /** 考前清单里出现过的错题记录。 */
  const examRecords = computed(() => finals.value?.records ?? [])
  /** 考前清单涉及的去重学科列表。 */
  const examSubjects = computed(() => [...new Set(examRecords.value.map(item => item.subject).filter(Boolean))])
  /** 考前清单涉及的去重知识点列表。 */
  const examPoints = computed(() => [...new Set(examRecords.value
    .map(item => item.knowledgePointName).filter((name): name is string => Boolean(name?.trim())))])

  /**
   * 加载本周计划、月末回归计划、统计、考前清单与错题看板（并行，允许部分失败）。
   * 副作用：写上述状态；失败时回退到本地缓存的周计划并置 offline；
   * 并发保护：request 自增，回包时已不是最新请求则整体丢弃。
   */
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
  /** 复习弹层是否打开。 */
  const reviewOpen = ref(false)
  /** 服务端返回的本槽位最新状态。 */
  const result = ref<ReviewStateResult>()
  /** 提交复习结果进行中，用于禁用结果按钮。 */
  const saving = ref(false)
  /** 变式题输入框内容，仅接受整数（含负号）。 */
  const answer = ref('')
  /** 变式题判定结果：true 答对、false 答错、undefined 未提交。 */
  const submitted = ref<boolean>()
  /** 本次会话已用过的变式题签名，用于避免重复出同一道。 */
  const usedVariants = ref(new Set<string>())
  /** 当前复习条目对应的错题看板行（含题面与图片数量）。 */
  const original = computed(() => reviewing.value ? rowByQuestion.value.get(reviewing.value.record.questionId) : undefined)
  /** 后端 write_numbers_as_strings 会把 figureCount 下发成字符串，"0" 在模板里是真值，先归一成数字。 */
  const originalFigureCount = computed(() => Number(original.value?.figureCount) || 0)
  /** 当前复习阶段，弹层未打开时按第一阶段兜底。 */
  const stage = computed<ReviewStage>(() => reviewing.value?.stage ?? 'w1_morning')
  /** 当前阶段对应的动作类型（原题自测 / 变式题 / 验收 / 月末回顾）。 */
  const action = computed(() => actionForStage(stage.value))
  /**
   * 按阶段本地生成的变式题：仅变式阶段且为数学学科、且有知识点名时才生成。
   * @returns 生成的题目对象，条件不满足时为 undefined。
   */
  const exercise = computed(() => {
    const entry = reviewing.value
    if (!entry || action.value !== 'variant' || !/math|数学/i.test(entry.record.subject ?? '')) return undefined
    const point = entry.record.knowledgePointName?.trim()
    if (!point) return undefined
    return variation(point, new Set([...usedVariants.value, original.value?.content ?? '']))
  })
  /** 提交后 usedVariants 变化会立刻换新题，展示仍用刚作答的那道，参考答案才不会和题干错位。 */
  const answeredExercise = ref<ReturnType<typeof variation>>()
  /** 弹层实际展示的变式题：优先本次已作答的那道，否则用最新生成的题目。 */
  const shownExercise = computed(() => answeredExercise.value ?? exercise.value)
  /** 各阶段的操作提示文案，引导用户先自测再选结果。 */
  const actionHint = computed(() => {
    switch (action.value) {
      case 'variant': return '同类题练习：独立完成下面这道题，提交后按答案判定结果。'
      case 'acceptance': return '第四周验收：独立完成原题后，按实际表现选择结果。'
      case 'monthly_recap': return '月末回归：答案已遮住，独立完成后再选择结果，答对即进入休眠。'
      default: return '原题自测：答案已遮住，先口述错因和正确思路，再按实际表现选择。'
    }
  })

  /**
   * 打开某条复习槽位：清空上一次的作答与判定结果。
   * 副作用：修改弹层状态；无复习权限时直接忽略。
   */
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

  /** 统计与考前清单的轻量刷新：提交成功后调用，避免整页重载。 */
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

  /**
   * 提交复习结果：按阶段换算动作与是否修正后上报，并把服务端状态回写到看板。
   * @param outcome 复习结果（顺畅 / 答错 / 需再练等），由模板按阶段给出。
   * 副作用：发请求、弹成功提示、刷新统计；重复提交时提示不作重复记录。
   */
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

  /**
   * 变式题提交：答对记「顺畅」，答错记「答错」，两者都对应是否答对。
   * 输入不是整数或没有生成题目时不做任何处理。
   */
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

  /**
   * 生成跳转到原题结果的链接：带上 practiceId 与 questionId，结果页可直接定位到该题。
   * @param item 考前清单条目；看板里找不到对应行时 practiceId 为空串。
   */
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
