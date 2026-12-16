/**
 * 家长报告页的组合式函数模块。
 *
 * 职责：按路由参数（学生、周期、日期、学段、学科）加载家长视角的学情报告，
 * 并在本周无数据时自动扩大到月 / 季度；同时提供分享链接、访问码与家长回执横条。
 * 依赖接口：@/api/exam 的 weeklyStudy / shareReport / createReportCode / teacherReportFollowup，
 * @/api/student 的 studentDetail，学科与学段来自 @/api/practiceSubjects。
 * 生命周期：onActivated 加载、onDeactivated 作废在途请求；无定时器，不需要额外清理。
 */
import { computed, onActivated, onDeactivated, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import {
  createReportCode, shareReport, teacherReportFollowup, weeklyStudy,
  type ReportFollowupState, type WeeklyStudy,
} from '@/api/exam'
import { ElMessage, ElMessageBox } from 'element-plus'
import { studentDetail } from '@/api/student'
import { practiceSchoolStages, practiceSubjectsForStage, type PracticeSchoolStage } from '@/api/practiceSubjects'

/**
 * 家长报告页的取数：路由筛选、报告加载、家长回执横条与家长链接 / 访问码。
 * 副作用：进入与路由参数变化时都会取报告与回执；分享与访问码会发请求并向剪贴板 / 弹窗输出。
 * @returns 报告状态、路由派生筛选与操作方法（成员含义见各自声明处）。
 */
export function useParentReport() {
  const route = useRoute()
  /** 学生姓名，来自学生详情接口。 */
  const studentName = ref('')
  /** 家长视角的报告数据。 */
  const report = ref<WeeklyStudy>()
  /** 报告是否在加载。 */
  const loading = ref(false)
  /** 报告是否加载失败。 */
  const failed = ref(false)
  let active = false
  let revision = 0

  /** 路由上的学生 ID，空串表示缺失（此时不加载）。 */
  const studentId = computed(() => typeof route.query.studentId === 'string' ? route.query.studentId : '')
  /** 路由上的统计周期，非法值回退为 week。 */
  const period = computed<'week' | 'month' | 'quarter'>(() => route.query.period === 'month' || route.query.period === 'quarter' ? route.query.period : 'week')
  /** 路由上的周期起始日期，空串表示由后端决定。 */
  const periodDate = computed(() => typeof route.query.week === 'string' ? route.query.week : '')
  /** 路由上的学段，必须是 practiceSchoolStages 的键，否则为空串（不限）。 */
  const stage = computed<PracticeSchoolStage | ''>(() => {
    const value = typeof route.query.stage === 'string' ? route.query.stage : ''
    return Object.prototype.hasOwnProperty.call(practiceSchoolStages, value) ? value as PracticeSchoolStage : ''
  })
  /** 路由上的学科筛选，空串表示全部。 */
  const subject = computed(() => typeof route.query.subject === 'string' ? route.query.subject : '')
  /** 实际出数的周期：本周无数据时会自动放宽到月 / 季度，这里记录放宽后的结果。 */
  const resolvedPeriod = ref<'week' | 'month' | 'quarter'>('week')
  /** 展示用周期：优先自动放宽后的周期。 */
  const displayPeriod = computed(() => resolvedPeriod.value || period.value)
  /** 学科选项：按学段给出，报告有数据时只保留出现过的学科，数学 / 英语优先排序。 */
  const subjectOptions = computed(() => practiceSubjectsForStage(stage.value)
    .filter(([code]) => !report.value?.subjects?.length || report.value.subjects.includes(code))
    .sort((a, b) => {
      const priority = (label: string) => label.includes('数学') ? 0 : label.includes('英语') ? 1 : 2
      return priority(a[1]) - priority(b[1]) || a[1].localeCompare(b[1], 'zh-CN')
    }))

  /** 分享链接是否在生成中。 */
  const sharing = ref(false)
  /**
   * 生成家长分享链接并复制到剪贴板。
   * 副作用：发请求（有效期 30 天）、写剪贴板、提示结果；浏览器不支持剪贴板时仅在提示里给出链接。
   */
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
  /**
   * 生成家长访问码：家长在 /report/access 输入后即可查看本周期报告。
   * 副作用：发请求并弹出访问码对话框；失败时提示。
   */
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
  /** 回执结果编码到中文名：done 已完成、partial 部分完成、none 未完成。 */
  const followupResultNames: Record<string, string> = { done: '已完成', partial: '部分完成', none: '未完成' }
  let followupRevision = 0
  /** 回执横条文案：家长已读时间 + 本周约定 + 周末回顾，三段用「·」连接。 */
  const followupText = computed(() => {
    const state = followup.value
    if (!state) return ''
    const parts = [state.viewedAt ? `家长已读 ${state.viewedAt.slice(5, 16)}` : '家长尚未查看']
    if (state.action?.text) parts.push(`约定：${state.action.text}`)
    if (state.review?.result) parts.push(`回顾：${followupResultNames[state.review.result] || '已记录'}`)
    return parts.join(' · ')
  })

  /**
   * 单独加载家长回执：失败时静默隐藏横条，不影响报告主体。
   * 并发保护：followupRevision 自增，回包时已不是最新请求则丢弃。
   */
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

  /**
   * 加载家长报告：并行取学生姓名与学情报告，并顺带刷新回执。
   * 副作用：写 studentName / report / loading / failed；
   * 本周没有批改数据时依次尝试月、季度报告并记录实际周期，回包过期时丢弃。
   */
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
