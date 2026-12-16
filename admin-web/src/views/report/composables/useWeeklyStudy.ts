/**
 * 学情报告页的组合式函数模块。
 *
 * 职责：周 / 月 / 季度报告的取数、周期切换、学科与学员筛选，以及学习计划的生成与轮询。
 * 依赖接口：@/api/exam 的 weeklyStudy / weeklyStudyPlan / practiceManagedStudents；
 * 实时刷新依赖 @/composables/usePracticeEvents，断开时退回 45 秒轮询。
 * 生命周期：onActivated 加载、onDeactivated 关闭证据弹窗并让在途请求作废，
 * onUnmounted 清除计划重试定时器与轮询定时器。
 */
import { computed, onActivated, onDeactivated, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import { useUserStore } from '@/stores/modules/user'
import { practiceManagedStudents, weeklyStudy, weeklyStudyPlan } from '@/api/exam'
import type { ManagedStudent, StudyFilters, WeeklyPlan, WeeklyStudy } from '@/api/exam'
import { practiceSubjects } from '@/api/practiceSubjects'
import { usePracticeEvents } from '@/composables/usePracticeEvents'
import { calendarDate, hasAnswers, today } from '../weeklyReportFormat'

/**
 * 学情报告的取数、周期切换与页面生命周期；切换周期/学科后需要关闭的证据弹窗由调用方注入。
 * @param closeEvidence 关闭证据（原题）弹窗的回调；切换筛选或离开页面时调用，避免展示过期证据。
 * @returns 报告数据、周期控制与生成计划方法（成员含义见各自声明处）。
 */
export function useWeeklyStudy(closeEvidence: () => void) {
  const route = useRoute()
  const user = useUserStore()
  const permissions = usePermissionStore()
  /** 是否可生成学习计划：当前页面不在只读页列表中。 */
  const canGeneratePlan = computed(() => !permissions.effective.readOnlyPages.includes(route.path))
  /** 当前角色编码，store 缺失时回退到 localStorage。 */
  const role = computed(() => user.userInfo?.role || localStorage.getItem('role') || '')
  /** 是否本人的学情报告页（ReportMine 且角色为学生）。 */
  const studentProfile = computed(() => route.name === 'ReportMine' && (role.value || user.userInfo?.userType) === 'STUDENT')
  /** 是否为「查看某学生」模式：ReportStudent 且角色为管理员或教师。 */
  const managed = computed(() => route.name === 'ReportStudent' &&
    ['SUPER_ADMIN', 'ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN', 'TEACHER'].includes(role.value))
  /** 可查看的学生列表（教师 / 管理员可见）。 */
  const students = ref<ManagedStudent[]>([])
  /** 学生列表是否在加载。 */
  const studentsLoading = ref(false)
  /** 当前查看的学生 ID，仅管理视角且路由带参数时有值。 */
  const studentId = computed(() => managed.value && typeof route.query.studentId === 'string' ? route.query.studentId : '')
  /** 当前查看的学生姓名，用于标题展示。 */
  const studentName = computed(() => students.value.find(student => String(student.id) === studentId.value)?.name)
  /** 学科筛选，空串表示全部学科。 */
  const subject = ref('')
  /** 指定周期起始日期，空串表示由后端取最近一周 / 一月 / 一季。 */
  const week = ref('')
  /** 当前报告数据。 */
  const report = ref<WeeklyStudy>()
  /** 当前周期对应的学习计划。 */
  const plan = ref<WeeklyPlan>()
  /** 报告是否在加载。 */
  const loading = ref(false)
  /** 报告是否加载失败。 */
  const failed = ref(false)
  /** 学习计划是否在加载。 */
  const planLoading = ref(false)
  /** 学习计划是否加载失败。 */
  const planFailed = ref(false)
  /** 是否展开全部条目（模板控制折叠）。 */
  const showAll = ref(false)
  /** 查看历史时选中的错题 / 记录 ID，空串表示未选中。 */
  const historyId = ref('')
  let active = false
  let request = 0
  let planRequest = 0
  let planSignature = ''
  let planRetry: ReturnType<typeof setTimeout> | undefined

  /** 统计周期：周 / 月 / 季度。 */
  const period = ref<NonNullable<StudyFilters['period']>>('week')
  /** 周期中文名，用于按钮与标题文案。 */
  const periodName = computed(() => ({ week: '周', month: '月', quarter: '季度' })[period.value])
  /** 拼装当前请求参数；管理视角才带 studentId。 */
  const filters = (): StudyFilters => ({
    studentId: managed.value ? studentId.value || undefined : undefined,
    week: week.value || undefined,
    period: period.value,
    subject: subject.value || undefined
  })

  /**
   * 计算前后一个周期的起始日期。
   * @param direction 1 为下一个周期，-1 为上一个周期。
   * @returns 起始日期字符串；报告未加载时为 ''（此时不允许切换）。
   */
  function periodDate(direction: number) {
    const start = report.value?.current.from
    if (!start) return ''
    const date = new Date(start + 'T00:00:00Z')
    if (period.value === 'week') date.setUTCDate(date.getUTCDate() + 7 * direction)
    else date.setUTCMonth(date.getUTCMonth() + (period.value === 'month' ? 1 : 3) * direction)
    return calendarDate(date.toISOString())
  }
  /** 切到上一个 / 下一个周期：不允许超过今天，因此未来周期无效。 */
  function movePeriod(direction: number) {
    const date = periodDate(direction)
    if (date && date <= today()) week.value = date
  }
  /** 是否还能往下一个周期翻：已有报告且下一周期起点不晚于今天。 */
  const canAdvance = computed(() => !!report.value && periodDate(1) <= today())

  /** 报告中出现过的学科，用于在固定学科表之外补充选项。 */
  const historicalSubjects = ref<string[]>([])
  /** 学科下拉选项：内置学科 + 历史学科 + 当前选中学科（去重）。 */
  const subjectOptions = computed(() => [...new Set([
    ...Object.keys(practiceSubjects), ...historicalSubjects.value, ...(subject.value ? [subject.value] : []),
  ])])
  /** 当前报告是否为「本周无作答、自动回退到最近有数据的一周」的结果。 */
  const fallbackToHistory = ref(false)

  /**
   * 取学习计划，可选择是否触发生成。
   * @param parameters 报告筛选参数，与报告保持一致。
   * @param signature 计划签名，用于判断报告数据是否变化。
   * @param generate 为真时请求后端生成计划；返回 pending 时 2.5 秒后自动重试一次。
   * 副作用：写 plan / planLoading / planFailed，并可能挂起一个重试定时器（由卸载时清除）。
   */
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

  /**
   * 重新加载报告。
   * @param clear 为真时先清空报告与计划（用于筛选条件变化的场景，避免短暂显示旧数据）。
   * 副作用：发请求、写 report / plan；页面未激活时直接返回，回包晚于新请求时丢弃；
   * 本周无作答数据且存在更近的历史时，自动回退到最近有数据的一周。
   */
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

  /** 拉取教师 / 管理员可查看的学生列表；非管理视角直接跳过。 */
  async function loadStudents() {
    if (!managed.value) return
    studentsLoading.value = true
    try {
      students.value = (await practiceManagedStudents()).data || []
    } catch { students.value = [] }
    finally { studentsLoading.value = false }
  }

  /**
   * 生成学习计划：用当前筛选条件与计划签名请求后端生成。
   * 副作用：发请求；结果 pending 时会在 2.5 秒后自动重试。
   */
  function generatePlan() {
    void loadPlan(filters(), planSignature, true)
  }

  // 进入页面时加载学生列表与报告；离开时作废在途请求并关闭证据弹窗。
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
  // 卸载时必须清掉计划重试与 45 秒轮询，否则离开页面后仍会发请求。
  onUnmounted(() => {
    clearTimeout(planRetry)
    clearInterval(poll)
  })
  watch([studentId, subject, week], () => { if (active) { closeEvidence(); void refresh(true) } })
  /** 练习事件流是否已连通；连通时不再走 45 秒轮询。 */
  const live = usePracticeEvents(() => { void refresh() }, studentId)
  /**
   * 45 秒兜底轮询：事件流断开、未手动指定周期且不在加载中时才刷新，
   * 避免与 WebSocket 推送重复请求。卸载时清除。
   */
  const poll = setInterval(() => {
    if (active && !live.value && !week.value && !loading.value) void refresh()
  }, 45000)

  return {
    canGeneratePlan, studentProfile, managed, students, studentsLoading, studentId, studentName,
    subject, week, report, plan, loading, failed, planLoading, planFailed, showAll, historyId,
    period, periodName, filters, subjectOptions, fallbackToHistory, canAdvance, movePeriod,
    refresh, generatePlan
  }
}
