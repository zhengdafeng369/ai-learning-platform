import { computed, onActivated, onDeactivated, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import {
  createReportCode, shareReport, teacherReportFollowup, weeklyStudy,
  type ReportFollowupState, type WeeklyStudy,
} from '@/api/exam'
import { ElMessage, ElMessageBox } from 'element-plus'
import { studentDetail } from '@/api/student'
import { practiceSchoolStages, practiceSubjectsForStage, type PracticeSchoolStage } from '@/api/practiceSubjects'

/** 家长报告页的取数：路由筛选、报告加载、家长回执横条与家长链接 / 访问码。 */
export function useParentReport() {
  const route = useRoute()
  const studentName = ref('')
  const report = ref<WeeklyStudy>()
  const loading = ref(false)
  const failed = ref(false)
  let active = false
  let revision = 0

  const studentId = computed(() => typeof route.query.studentId === 'string' ? route.query.studentId : '')
  const period = computed<'week' | 'month' | 'quarter'>(() => route.query.period === 'month' || route.query.period === 'quarter' ? route.query.period : 'week')
  const periodDate = computed(() => typeof route.query.week === 'string' ? route.query.week : '')
  const stage = computed<PracticeSchoolStage | ''>(() => {
    const value = typeof route.query.stage === 'string' ? route.query.stage : ''
    return Object.prototype.hasOwnProperty.call(practiceSchoolStages, value) ? value as PracticeSchoolStage : ''
  })
  const subject = computed(() => typeof route.query.subject === 'string' ? route.query.subject : '')
  const resolvedPeriod = ref<'week' | 'month' | 'quarter'>('week')
  const displayPeriod = computed(() => resolvedPeriod.value || period.value)
  const subjectOptions = computed(() => practiceSubjectsForStage(stage.value)
    .filter(([code]) => !report.value?.subjects?.length || report.value.subjects.includes(code))
    .sort((a, b) => {
      const priority = (label: string) => label.includes('数学') ? 0 : label.includes('英语') ? 1 : 2
      return priority(a[1]) - priority(b[1]) || a[1].localeCompare(b[1], 'zh-CN')
    }))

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

  watch([studentId, period, periodDate, subject, stage], load)
  onActivated(() => { active = true; void load() })
  onDeactivated(() => { active = false; revision++; followupRevision++ })

  return {
    studentName, report, loading, failed, studentId, period, periodDate, stage, subject,
    resolvedPeriod, displayPeriod, subjectOptions, sharing, copyShareLink, showAccessCode,
    followup, followupText, load, loadFollowup,
  }
}
