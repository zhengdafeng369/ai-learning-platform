/**
 * 批改结果页的组合式函数模块。
 *
 * 职责：练习结果的取数与轮询、题目切片预览、判分统计口径（正确率 / 难度分组 / 识别质量）与展示格式化。
 * 依赖接口：@/api/exam 的 practiceResult（结果详情）与 practiceQuestionCrop（题目切片，可中止）。
 * 生命周期：结果处理中或存在待识别题目时每 3 秒轮询一次，onUnmounted 里清除定时器并释放切片 ObjectURL；
 * 切换 practiceId 时旧的请求结果会被丢弃。
 */
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ROLE, usePermissionStore } from '@/stores/permission'
import { practiceQuestionCrop, practiceResult } from '@/api/exam'
import type { ExamResultDetail, QuestionDetail } from '@/api/exam'
import { displayQuestionContent } from '@/utils/questionDisplay'

/**
 * 题干是否引用了配图（如图 / 见图 / 图中 / 示意图等）。
 * 用于决定结果页是否必须展示原卷配图，避免只剩文字造成误判。
 */
export function referencesFigure(content: string) {
  return /如图|见图|下图|图中|图\s*[（(]\s*\d+\s*[）)]|示意图/.test(content)
}

/** 题干是否引用了表格（表中 / 如表 / 任务一 + 任务二形式），引用表格时需保留原始排版。 */
export function referencesTable(content: string) {
  return /表中|表内|下表|如表|见表/.test(content) || /任务一[\s\S]*任务二/.test(content)
}

/**
 * 清理图形解析混入的坐标轴噪声，并把配图标记放回题干原位置。
 * @param question 题目详情；优先用 originalDisplayContent，缺失时退回 content。
 * @returns 可直接渲染的题干文本，figureCount 会归一成数字后参与占位还原。
 */
export function displayContent(question: QuestionDetail) {
  const raw = question.originalDisplayContent || question.content || ''
  return displayQuestionContent(raw, Number(question.figureCount) || 0)
}

/**
 * 不打分模式：只显示"已读作答 / 未读作答"两种状态
 * @returns blank 或空白作答时为「未读作答」，待人工复核时附带提示，其余为「已读作答」。
 */
export function questionReadStatus(question: QuestionDetail) {
  if (question.gradeStatus === 'blank' || !(question.studentAnswer || '').trim()) return '未读作答'
  if (question.gradeStatus === 'ungraded') return '已读作答 · 待人工复核'
  return '已读作答'
}

/**
 * 后端只回传 difficulty（1 简单 / 2 中等 / 3 困难），difficultyName 未填充；
 * 历史数据没有难度时显示「未标注」，不能拿默认数字顶替。
 * @returns 优先返回后端给的 difficultyName，否则按数字映射，未知值为「未标注」。
 */
export function difficultyLabel(question: QuestionDetail) {
  if (question.difficultyName?.trim()) return question.difficultyName
  switch (Number(question.difficulty)) {
    case 1: return '简单'
    case 2: return '中等'
    case 3: return '困难'
    default: return '未标注'
  }
}

/**
 * 掌握情况优先用 mastery_level；空值时按作答结果兜底，避免知识点只显示名称
 * @param point 知识点统计项，masteryLevel 为后端文案，outcome 为 correct / wrong / blank / uncertain。
 * @returns 可展示的掌握情况文案，两者都缺失时返回空串（模板需处理空串）。
 */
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
/** 单题判定结果：对 / 错 / 未作答 / 待复核。 */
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

/**
 * 识别结果页的数据装配：结果轮询、切片预览与判分统计口径都在这里，模板只负责展示。
 * 副作用：进入即按 practiceId 取结果；处理中 / 待识别时每 3 秒轮询，卸载时清定时器并释放切片 URL。
 * @returns 模板所需的角色可见性、结果状态、统计结果与切片操作（成员含义见各自声明处）。
 */
export function useGrading() {
  const route = useRoute()
  const router = useRouter()
  const permissions = usePermissionStore()
  /** 是否展示 OCR 诊断信息：仅平台管理员 / 机构管理员可见。 */
  const showOcrDiagnostics = computed(() => permissions.role === ROLE.SUPER_ADMIN ||
    permissions.role === ROLE.ADMIN || permissions.role === ROLE.TENANT_ADMIN)
  /** 学生端是否可生成同类练习：需角色为 STUDENT、已开通且结果页非只读。 */
  const canGenerateSimilar = computed(() => permissions.role === ROLE.STUDENT && permissions.effective.similarExerciseVisible &&
    !permissions.effective.readOnlyPages.includes('/exam/result'))
  /** 路由上的练习 ID，缺失时为空串（此时不取数）。 */
  const practiceId = computed(() => typeof route.query.practiceId === 'string' ? route.query.practiceId : '')
  /** 返回列表时要跳的路由名：从学生侧写 / 我的报告进入时回到原报告，其余回批改记录。 */
  const listRoute = computed(() => {
    const source = route.query.from
    return source === 'ReportStudent' || source === 'ReportMine' ? source : 'ExamRecord'
  })
  /** 返回列表：把 studentId 与 from 参数带回，保证学生侧写的上下文不丢。 */
  function returnToList() {
    return router.push({ name: listRoute.value, query: {
      studentId: typeof route.query.studentId === 'string' ? route.query.studentId : undefined,
      from: route.query.from === 'student-list' ? 'student-list' : undefined
    } })
  }
  /** 首次加载结果是否进行中。 */
  const loading = ref(false)
  /** 首次加载是否失败（失败时页面展示重试入口）。 */
  const loadFailed = ref(false)
  /** 练习结果详情，未加载完成前为 null。 */
  const result = ref<ExamResultDetail | null>(null)
  /** 是否化学卷：化学题依赖原题排版与符号，需强制展示原卷。 */
  const chemistry = computed(() => {
    const detail = result.value
    if (detail?.subject) return /chemistry|化学/i.test(detail.subject)
    return detail?.questions.some(question =>
      /化学方程式|化学平衡|mol\s*[·⋅・]?\s*L|\((?:aq|g)\)\s*[+⇌→]/.test(question.content ?? '')) ?? false
  })
  /** 是否展示原题（而非 OCR 解析文本）：化学与物理卷都按原题展示。 */
  const useOriginalQuestion = computed(() => chemistry.value || /physics|物理/i.test(result.value?.subject ?? ''))
  /** 正在进行人工改判的题目，为 null 表示改判弹窗关闭。 */
  const editingQuestion = ref<QuestionDetail | null>(null)
  /** 后端是否允许人工改判（canManualGrade）。 */
  const canEditVerdict = computed(() => result.value?.canManualGrade === true)
  /**
   * 人工改判保存后的回调：关闭弹窗并重新拉取结果。
   * 副作用：请求失败时不抛错，改为提示用户刷新页面读取已保存结果。
   */
  async function onVerdictSaved() {
    editingQuestion.value = null
    try { await refreshRecognition(practiceId.value) }
    catch { /* 请求层已提示，可刷新页面读取已保存结果。 */ }
  }
  /** 从切片找不到答案时改看原卷，这里记录原卷对应的练习 ID。 */
  const originalPracticeId = ref<string | null>(null)
  /** 当前切片预览的 ObjectURL，关闭或替换时需撤销。 */
  const preview = ref<string>()
  /** 切片预览弹窗是否可见。 */
  const previewVisible = ref(false)
  /** 切片图片是否在下载中。 */
  const previewLoading = ref(false)
  /** 切片下载是否失败（失败时引导查看原卷）。 */
  const previewFailed = ref(false)
  /** 切片弹窗标题，形如「第 3 题切片」。 */
  const previewTitle = ref('')
  /** 是否展示批改质量诊断：仅超级管理员可见。 */
  const showGradingDiagnostics = computed(() => permissions.role === ROLE.SUPER_ADMIN)
  /** 批改质量概览：题目总数、缺题干数、有作答数、把空白判成错的数量，以及是否整体不可信。 */
  const gradingOverview = computed(() => {
    const questions = result.value?.questions ?? []
    const withoutStem = questions.filter(q => !q.content?.trim()).length
    const withAnswer = questions.filter(q => q.studentAnswer?.trim()).length
    const countedBlankAsWrong = questions.filter(q => q.gradeStatus === 'wrong'
      && q.gradingIssues?.some(issue => issue.step === '学生作答识别')).length
    const blocked = withAnswer === 0 && withoutStem * 2 > questions.length
    return { total: questions.length, withoutStem, withAnswer, countedBlankAsWrong, blocked }
  })
  /** 批改问题按「步骤 + 原因」归组，numbers 为受影响题号，便于一次性排查同类问题。 */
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
  /** 已展开的题卡下标集合，从学生侧写跳转时会自动展开定位到的那一题。 */
  const expandedQuestions = ref<number[]>([])
  /** 是否仍有题目在识别中（识别完需再刷新一次拿最终结果）。 */
  const pendingRecognition = computed(() => !!result.value?.questions.some(q => q.recognitionPending))
  /** 批改是否在处理中（后端 status=1）。 */
  const processing = computed(() => result.value?.status === 1)
  /** 批改是否失败（后端 status=3）。 */
  const failed = computed(() => result.value?.status === 3)
  // 处理中时所有操作只读（手动打分、类似练习、收藏原题、查看切片等都禁用）
  /** 只读态：处理中禁止任何会改变结果的交互。 */
  const readOnly = computed(() => processing.value)
  let recognitionTimer: ReturnType<typeof setTimeout> | undefined
  let activeView = true

  /** 拉一次结果详情；仅在仍是当前 practiceId 时回写，避免切换页面后串数据。 */
  async function refreshRecognition(id: string) {
    const response = await practiceResult(id)
    if (id === practiceId.value && response.data) result.value = response.data
  }

  /**
   * 按需安排下一次结果轮询：只有处理中或存在待识别题目时才继续。
   * 副作用：递归 setTimeout（3 秒），卸载或切换练习后自然停止。
   */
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

  /** 关闭切片预览：中止在途请求并撤销预览 ObjectURL。 */
  function clearPreview() {
    previewController?.abort()
    previewController = undefined
    if (preview.value) URL.revokeObjectURL(preview.value)
    preview.value = undefined
  }

  /**
   * 打开某题的切片预览：按 cropQuestionId 下载切片图。
   * 副作用：发请求（可被 clearPreview 中止）、创建 ObjectURL；无切片 ID 时直接返回。
   */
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
  /**
   * 从切片弹窗切到原卷：关闭预览并把 practiceId 记到 originalPracticeId 供原卷视图使用。
   * 副作用：清空切片预览与 ObjectURL。
   */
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
  /** 作答统计：题目总数、已读作答数，blank 为未读作答数。 */
  const readStats = computed(() => {
    const questions = result.value?.questions ?? []
    const answered = questions.filter(q => (q.studentAnswer || '').trim()).length
    return { total: questions.length, answered, blank: questions.length - answered }
  })

  /** 判分统计：总数与对 / 错 / 未作答 / 待复核计数，rate 只按已判对错计算，无判定时为 null。 */
  const gradeStats = computed(() => {
    const tally = emptyTally()
    for (const question of result.value?.questions ?? []) {
      tally.total++
      tally[verdictOf(question)]++
    }
    return withRate(tally)
  })

  // 按难度分组统计对错；未标注难度单独成行，不并入任何一档
  // 按难度分组统计对错；未标注难度单独成行，不并入任何一档
  /** 按难度（简单 / 中等 / 困难 / 未标注）分组的对错统计，只保留有题目的档位。 */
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
