import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ROLE, usePermissionStore } from '@/stores/permission'
import { practiceQuestionCrop, practiceResult } from '@/api/exam'
import type { ExamResultDetail, QuestionDetail } from '@/api/exam'
import { displayQuestionContent } from '@/utils/questionDisplay'

export function referencesFigure(content: string) {
  return /如图|见图|下图|图中|图\s*[（(]\s*\d+\s*[）)]|示意图/.test(content)
}

export function referencesTable(content: string) {
  return /表中|表内|下表|如表|见表/.test(content) || /任务一[\s\S]*任务二/.test(content)
}

// 清理图形解析混入的坐标轴噪声，并把配图标记放回题干原位置。
export function displayContent(question: QuestionDetail) {
  const raw = question.originalDisplayContent || question.content || ''
  return displayQuestionContent(raw, Number(question.figureCount) || 0)
}

// 不打分模式：只显示"已读作答 / 未读作答"两种状态
export function questionReadStatus(question: QuestionDetail) {
  if (question.gradeStatus === 'blank' || !(question.studentAnswer || '').trim()) return '未读作答'
  if (question.gradeStatus === 'ungraded') return '已读作答 · 待人工复核'
  return '已读作答'
}

// 后端只回传 difficulty（1 简单 / 2 中等 / 3 困难），difficultyName 未填充；
// 历史数据没有难度时显示「未标注」，不能拿默认数字顶替。
export function difficultyLabel(question: QuestionDetail) {
  if (question.difficultyName?.trim()) return question.difficultyName
  switch (Number(question.difficulty)) {
    case 1: return '简单'
    case 2: return '中等'
    case 3: return '困难'
    default: return '未标注'
  }
}

// 掌握情况优先用 mastery_level；空值时按作答结果兜底，避免知识点只显示名称
export function masteryLabel(point: { masteryLevel?: string; outcome?: string }) {
  if (point.masteryLevel?.trim()) return point.masteryLevel
  switch (point.outcome) {
    case 'correct': return '已掌握'
    case 'wrong': return '未掌握'
    case 'blank': return '未作答'
    case 'uncertain': return '待评估'
    default: return ''
  }
}

// 判分统计：以 gradeStatus 为准，历史数据缺状态时用 isCorrect 兜底
type Verdict = 'correct' | 'wrong' | 'blank' | 'ungraded'
function verdictOf(question: QuestionDetail): Verdict {
  const status = question.gradeStatus
  if (status === 'correct' || status === 'wrong' || status === 'blank' || status === 'ungraded') return status
  if (question.isCorrect === true) return 'correct'
  if (question.isCorrect === false) return 'wrong'
  return 'ungraded'
}

function emptyTally() {
  return { total: 0, correct: 0, wrong: 0, blank: 0, ungraded: 0 }
}

// 正确率只按已判定的对错计算，未作答与待复核不参与分母
function withRate(tally: ReturnType<typeof emptyTally>) {
  const judged = tally.correct + tally.wrong
  return { ...tally, rate: judged ? Math.round(tally.correct / judged * 100) : null }
}

function difficultyName(level: number) {
  return level === 1 ? '简单' : level === 2 ? '中等' : '困难'
}

/** 识别结果页的数据装配：结果轮询、切片预览与判分统计口径都在这里，模板只负责展示。 */
export function useGrading() {
  const route = useRoute()
  const router = useRouter()
  const permissions = usePermissionStore()
  const showOcrDiagnostics = computed(() => permissions.role === ROLE.SUPER_ADMIN ||
    permissions.role === ROLE.ADMIN || permissions.role === ROLE.TENANT_ADMIN)
  const canGenerateSimilar = computed(() => permissions.role === ROLE.STUDENT && permissions.effective.similarExerciseVisible &&
    !permissions.effective.readOnlyPages.includes('/exam/result'))
  const practiceId = computed(() => typeof route.query.practiceId === 'string' ? route.query.practiceId : '')
  const listRoute = computed(() => {
    const source = route.query.from
    return source === 'ReportStudent' || source === 'ReportMine' ? source : 'ExamRecord'
  })
  function returnToList() {
    return router.push({ name: listRoute.value, query: {
      studentId: typeof route.query.studentId === 'string' ? route.query.studentId : undefined,
      from: route.query.from === 'student-list' ? 'student-list' : undefined
    } })
  }
  const loading = ref(false)
  const loadFailed = ref(false)
  const result = ref<ExamResultDetail | null>(null)
  const chemistry = computed(() => {
    const detail = result.value
    if (detail?.subject) return /chemistry|化学/i.test(detail.subject)
    return detail?.questions.some(question =>
      /化学方程式|化学平衡|mol\s*[·⋅・]?\s*L|\((?:aq|g)\)\s*[+⇌→]/.test(question.content ?? '')) ?? false
  })
  const useOriginalQuestion = computed(() => chemistry.value || /physics|物理/i.test(result.value?.subject ?? ''))
  const editingQuestion = ref<QuestionDetail | null>(null)
  const canEditVerdict = computed(() => result.value?.canManualGrade === true)
  async function onVerdictSaved() {
    editingQuestion.value = null
    try { await refreshRecognition(practiceId.value) }
    catch { /* 请求层已提示，可刷新页面读取已保存结果。 */ }
  }
  const originalPracticeId = ref<string | null>(null)
  const preview = ref<string>()
  const previewVisible = ref(false)
  const previewLoading = ref(false)
  const previewFailed = ref(false)
  const previewTitle = ref('')
  const showGradingDiagnostics = computed(() => permissions.role === ROLE.SUPER_ADMIN)
  const gradingOverview = computed(() => {
    const questions = result.value?.questions ?? []
    const withoutStem = questions.filter(q => !q.content?.trim()).length
    const withAnswer = questions.filter(q => q.studentAnswer?.trim()).length
    const countedBlankAsWrong = questions.filter(q => q.gradeStatus === 'wrong'
      && q.gradingIssues?.some(issue => issue.step === '学生作答识别')).length
    const blocked = withAnswer === 0 && withoutStem * 2 > questions.length
    return { total: questions.length, withoutStem, withAnswer, countedBlankAsWrong, blocked }
  })
  const gradingIssueGroups = computed(() => {
    const groups = new Map<string, { step: string; reason: string; numbers: string[] }>()
    for (const question of result.value?.questions ?? []) {
      for (const issue of question.gradingIssues ?? []) {
        const key = JSON.stringify([issue.step, issue.reason])
        const group = groups.get(key) ?? { ...issue, numbers: [] }
        group.numbers.push(String(question.questionNo))
        groups.set(key, group)
      }
    }
    return [...groups.values()]
  })
  const expandedQuestions = ref<number[]>([])
  const pendingRecognition = computed(() => !!result.value?.questions.some(q => q.recognitionPending))
  const processing = computed(() => result.value?.status === 1)
  const failed = computed(() => result.value?.status === 3)
  // 处理中时所有操作只读（手动打分、类似练习、收藏原题、查看切片等都禁用）
  const readOnly = computed(() => processing.value)
  let recognitionTimer: ReturnType<typeof setTimeout> | undefined
  let activeView = true

  async function refreshRecognition(id: string) {
    const response = await practiceResult(id)
    if (id === practiceId.value && response.data) result.value = response.data
  }

  function scheduleRecognitionRefresh() {
    clearTimeout(recognitionTimer)
    if (!activeView || !practiceId.value) return
    // 处理中或有待识别题目时都需要轮询
    if (!pendingRecognition.value && !processing.value) return
    const id = practiceId.value
    recognitionTimer = setTimeout(async () => {
      try { await refreshRecognition(id) } catch { /* Allow a transient request failure. */ }
      if (id === practiceId.value) scheduleRecognitionRefresh()
    }, 3000)
  }

  watch([pendingRecognition, processing, practiceId], scheduleRecognitionRefresh)

  let previewController: AbortController | undefined

  function clearPreview() {
    previewController?.abort()
    previewController = undefined
    if (preview.value) URL.revokeObjectURL(preview.value)
    preview.value = undefined
  }

  async function openCrop(question: QuestionDetail) {
    if (!question.cropQuestionId) return
    clearPreview()
    const controller = new AbortController()
    previewController = controller
    previewTitle.value = `第 ${question.questionNo} 题切片`
    previewVisible.value = true
    previewLoading.value = true
    previewFailed.value = false
    try {
      const file = await practiceQuestionCrop(practiceId.value, question.cropQuestionId, undefined, controller.signal)
      if (!controller.signal.aborted) preview.value = URL.createObjectURL(file)
    } catch {
      if (!controller.signal.aborted) previewFailed.value = true
    } finally {
      if (!controller.signal.aborted) previewLoading.value = false
    }
  }

  // 切片错位时以原卷为准：从切片弹窗直接跳到原卷，避免只剩一张对不上的图
  function openOriginalFromCrop() {
    previewVisible.value = false
    clearPreview()
    originalPracticeId.value = practiceId.value
  }

  watch(practiceId, async (id, _oldId, onCleanup) => {
    result.value = null
    editingQuestion.value = null
    originalPracticeId.value = null
    loadFailed.value = false
    loading.value = false
    previewVisible.value = false
    clearPreview()
    if (!id) return
    let active = true
    onCleanup(() => { active = false })
    loading.value = true
    try {
      const res = await practiceResult(id)
      if (active) {
        result.value = res.data
        const index = result.value?.questions.findIndex(q => q.questionId === route.query.questionId) ?? -1
        expandedQuestions.value = index < 0 ? [] : [index]
      }
    } catch {
      if (active) loadFailed.value = true
    } finally {
      if (active) loading.value = false
    }
  }, { immediate: true })

  // 整体统计：题目总数 / 已读作答 / 未读作答
  const readStats = computed(() => {
    const questions = result.value?.questions ?? []
    const answered = questions.filter(q => (q.studentAnswer || '').trim()).length
    return { total: questions.length, answered, blank: questions.length - answered }
  })

  const gradeStats = computed(() => {
    const tally = emptyTally()
    for (const question of result.value?.questions ?? []) {
      tally.total++
      tally[verdictOf(question)]++
    }
    return withRate(tally)
  })

  // 按难度分组统计对错；未标注难度单独成行，不并入任何一档
  const difficultyStats = computed(() => {
    const buckets = new Map<number, ReturnType<typeof emptyTally>>()
    for (const question of result.value?.questions ?? []) {
      const level = Number(question.difficulty)
      const key = level === 1 || level === 2 || level === 3 ? level : 0
      const tally = buckets.get(key) ?? emptyTally()
      tally.total++
      tally[verdictOf(question)]++
      buckets.set(key, tally)
    }
    return [1, 2, 3, 0]
      .filter(level => (buckets.get(level)?.total ?? 0) > 0)
      .map(level => ({ label: level ? difficultyName(level) : '未标注', ...withRate(buckets.get(level)!) }))
  })

  onUnmounted(() => { activeView = false; clearPreview(); clearTimeout(recognitionTimer) })

  return {
    permissions, practiceId, listRoute, returnToList, loading, loadFailed, result, chemistry,
    useOriginalQuestion, editingQuestion, canEditVerdict, onVerdictSaved, originalPracticeId,
    preview, previewVisible, previewLoading, previewFailed, previewTitle, showOcrDiagnostics,
    showGradingDiagnostics, gradingOverview, gradingIssueGroups, expandedQuestions, processing,
    failed, readOnly, clearPreview, openCrop, openOriginalFromCrop, canGenerateSimilar,
    readStats, gradeStats, difficultyStats
  }
}
