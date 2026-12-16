import { computed, onActivated, onDeactivated, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import { useUserStore } from '@/stores/modules/user'
import { practiceManagedStudents, weeklyStudy, weeklyStudyPlan } from '@/api/exam'
import type { ManagedStudent, StudyFilters, WeeklyPlan, WeeklyStudy } from '@/api/exam'
import { practiceSubjects } from '@/api/practiceSubjects'
import { usePracticeEvents } from '@/composables/usePracticeEvents'
import { calendarDate, hasAnswers, today } from '../weeklyReportFormat'

/** 学情报告的取数、周期切换与页面生命周期；切换周期/学科后需要关闭的证据弹窗由调用方注入。 */
export function useWeeklyStudy(closeEvidence: () => void) {
  const route = useRoute()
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
  const showAll = ref(false)
  const historyId = ref('')
  let active = false
  let request = 0
  let planRequest = 0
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

  const historicalSubjects = ref<string[]>([])
  const subjectOptions = computed(() => [...new Set([
    ...Object.keys(practiceSubjects), ...historicalSubjects.value, ...(subject.value ? [subject.value] : []),
  ])])
  const fallbackToHistory = ref(false)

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

  function generatePlan() {
    void loadPlan(filters(), planSignature, true)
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

  return {
    canGeneratePlan, studentProfile, managed, students, studentsLoading, studentId, studentName,
    subject, week, report, plan, loading, failed, planLoading, planFailed, showAll, historyId,
    period, periodName, filters, subjectOptions, fallbackToHistory, canAdvance, movePeriod,
    refresh, generatePlan
  }
}
