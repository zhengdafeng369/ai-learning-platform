<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import MathText from '@/components/MathText.vue'
import QuestionText from '@/components/QuestionText.vue'
import SimilarExercise from '@/components/SimilarExercise.vue'
import { ROLE, usePermissionStore } from '@/stores/permission'
import ManualGradeDialog from '@/components/ManualGradeDialog.vue'
import QuestionFigures from '@/components/QuestionFigures.vue'
import PracticeOriginalImages from './PracticeOriginalImages.vue'
import { practiceQuestionCrop, practiceResult } from '@/api/exam'
import type { ExamResultDetail, QuestionDetail } from '@/api/exam'
import { displayQuestionContent } from '@/utils/questionDisplay'
import { reasonBody, reasonTag, reasonTagType } from '@/utils/errorReason'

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

function referencesFigure(content: string) {
  return /如图|见图|下图|图中|图\s*[（(]\s*\d+\s*[）)]|示意图/.test(content)
}

function referencesTable(content: string) {
  return /表中|表内|下表|如表|见表/.test(content) || /任务一[\s\S]*任务二/.test(content)
}

// 清理图形解析混入的坐标轴噪声，并把配图标记放回题干原位置。
function displayContent(question: QuestionDetail) {
  const raw = question.originalDisplayContent || question.content || ''
  return displayQuestionContent(raw, Number(question.figureCount) || 0)
}

// 不打分模式：只显示"已读作答 / 未读作答"两种状态
function questionReadStatus(question: QuestionDetail) {
  if (question.gradeStatus === 'blank' || !(question.studentAnswer || '').trim()) return '未读作答'
  if (question.gradeStatus === 'ungraded') return '已读作答 · 待人工复核'
  return '已读作答'
}

// 后端只回传 difficulty（1 简单 / 2 中等 / 3 困难），difficultyName 未填充；
// 历史数据没有难度时显示「未标注」，不能拿默认数字顶替。
function difficultyLabel(question: QuestionDetail) {
  if (question.difficultyName?.trim()) return question.difficultyName
  switch (Number(question.difficulty)) {
    case 1: return '简单'
    case 2: return '中等'
    case 3: return '困难'
    default: return '未标注'
  }
}

// 掌握情况优先用 mastery_level；空值时按作答结果兜底，避免知识点只显示名称
function masteryLabel(point: { masteryLevel?: string; outcome?: string }) {
  if (point.masteryLevel?.trim()) return point.masteryLevel
  switch (point.outcome) {
    case 'correct': return '已掌握'
    case 'wrong': return '未掌握'
    case 'blank': return '未作答'
    case 'uncertain': return '待评估'
    default: return ''
  }
}

// 整体统计：题目总数 / 已读作答 / 未读作答
const readStats = computed(() => {
  const questions = result.value?.questions ?? []
  const answered = questions.filter(q => (q.studentAnswer || '').trim()).length
  return { total: questions.length, answered, blank: questions.length - answered }
})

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
</script>

<template>
  <div class="result-container" :class="{ 'has-original-viewer': result }" v-loading="loading">
    <div class="result-header">
      <h2>识别结果</h2>
      <div>
        <el-button @click="returnToList">{{ listRoute === 'ExamRecord' ? '返回批改记录' : '返回学情报告' }}</el-button>
      </div>
    </div>
    <el-empty v-if="!loading && !result" :description="loadFailed ? '无法加载识别结果' : '暂无识别结果'" />
    <!-- 处理中：显示进度条 -->
    <div v-if="processing && result?.totalPages" class="progress-section">
      <el-progress
        :percentage="Math.round((result.processedPages ?? 0) / result.totalPages * 100)"
        :status="result.processedPages === result.totalPages ? 'success' : ''"
      />
      <p class="progress-text">正在批改：已处理 {{ result.processedPages ?? 0 }} / {{ result.totalPages }} 页，已识别 {{ result.questions?.length ?? 0 }} 题…</p>
      <p class="progress-hint">批改完成前，题目操作暂时不可用。</p>
    </div>
    <!-- 失败：显示错误信息 -->
    <el-alert
      v-if="failed && result?.gradingFailure"
      type="error"
      :closable="false"
      :title="result.gradingFailure"
      description="已保留部分识别结果，可查看下方题目。"
    />
    <p v-if="result?.similarSource" class="similar-action">
      同类解答练习 · 仿照
      <router-link :to="{ name: 'ExamResult', query: { practiceId: result.similarSource.practiceId, questionId: result.similarSource.questionId } }">
        《{{ result.similarSource.title }}》第 {{ result.similarSource.questionNo }} 题
      </router-link>
    </p>
    <el-alert v-if="showOcrDiagnostics && result?.failedPages" type="warning" :closable="false" :title="`部分页面识别失败：${result.failedPages}`" />
    <p v-if="result && permissions.role === ROLE.SUPER_ADMIN" class="similar-action">
      网上原卷：{{ result.onlineReference ? (result.onlineReference.found ? '已找到' : '未找到') : '无检索记录' }}
      <el-link v-if="result.onlineReference?.url" :href="result.onlineReference.url"
        target="_blank" rel="noopener noreferrer" type="primary">打开网上原卷</el-link>
    </p>
    <el-alert v-if="showGradingDiagnostics && result?.gradingFailure" type="error" :closable="false"
      :title="result.gradingFailure" />
    <el-card v-if="showGradingDiagnostics && gradingIssueGroups.length" class="grading-diagnostics">
      <template #header>识别诊断</template>
      <ul>
        <li v-for="group in gradingIssueGroups" :key="JSON.stringify([group.step, group.reason])">
          <strong>{{ group.step }} · {{ group.numbers.length }} 题</strong>
          <div>{{ group.reason }}</div>
          <small>题号 {{ group.numbers.join('、') }}</small>
        </li>
      </ul>
    </el-card>
    <el-card v-loading="loading" v-if="result">
      <!-- 统计口径：gradeStatus 判分结果，正确率只算已判定对错的题 -->
      <el-row :gutter="24">
        <el-col :xs="12" :sm="8" :md="4">
          <div class="stat-item">
            <div class="stat-value">{{ gradeStats.total }}</div>
            <div class="stat-label">题目总数</div>
          </div>
        </el-col>
        <el-col :xs="12" :sm="8" :md="4">
          <div class="stat-item">
            <div class="stat-value is-correct">{{ gradeStats.correct }}</div>
            <div class="stat-label">正确</div>
          </div>
        </el-col>
        <el-col :xs="12" :sm="8" :md="4">
          <div class="stat-item">
            <div class="stat-value is-wrong">{{ gradeStats.wrong }}</div>
            <div class="stat-label">错误</div>
          </div>
        </el-col>
        <el-col :xs="12" :sm="8" :md="4">
          <div class="stat-item">
            <div class="stat-value is-blank">{{ gradeStats.blank }}</div>
            <div class="stat-label">未作答</div>
          </div>
        </el-col>
        <el-col :xs="12" :sm="8" :md="4">
          <div class="stat-item">
            <div class="stat-value is-ungraded">{{ gradeStats.ungraded }}</div>
            <div class="stat-label">待复核</div>
          </div>
        </el-col>
        <el-col :xs="12" :sm="8" :md="4">
          <div class="stat-item">
            <div class="stat-value">{{ gradeStats.rate === null ? '—' : `${gradeStats.rate}%` }}</div>
            <div class="stat-label">正确率</div>
          </div>
        </el-col>
      </el-row>
      <p class="stat-note">
        共 {{ gradeStats.total }} 题 · 已读到作答 {{ readStats.answered }} · 未读到作答 {{ readStats.blank }} ·
        正确率 = 正确 ÷（正确 + 错误）
      </p>

      <h3>按难度统计对错</h3>
      <el-table v-if="difficultyStats.length" :data="difficultyStats" size="small" border class="difficulty-stats">
        <el-table-column prop="label" label="难度" min-width="90" />
        <el-table-column prop="total" label="题数" width="80" align="center" />
        <el-table-column prop="correct" label="正确" width="80" align="center" />
        <el-table-column prop="wrong" label="错误" width="80" align="center" />
        <el-table-column prop="blank" label="未作答" width="90" align="center" />
        <el-table-column prop="ungraded" label="待复核" width="90" align="center" />
        <el-table-column label="正确率" width="90" align="center">
          <template #default="{ row }">{{ row.rate === null ? '—' : `${row.rate}%` }}</template>
        </el-table-column>
      </el-table>
      <el-empty v-else description="暂无难度数据" :image-size="60" />

      <h3>逐题详情</h3>
      <el-empty v-if="!result.questions.length" description="暂无逐题结果" />
      <el-collapse v-else v-model="expandedQuestions">
        <el-collapse-item
          v-for="(question, index) in result.questions"
          :key="question.questionId || index"
          :name="index"
        >
          <template #title>
            <div class="question-title">
              <strong>第 {{ question.questionNo }} 题</strong>
              <el-tag size="small" :type="questionReadStatus(question) === '未读作答' ? 'info' : 'success'">
                {{ questionReadStatus(question) }}
              </el-tag>
              <!-- 判分有问题的题直接在逐题详情里修改，不再从批改记录列表进入 -->
              <el-tooltip v-if="canEditVerdict && !readOnly" placement="top"
                content="这道题判错了？对照原卷可修改题干、答案、错因和判定结果">
                <el-button class="question-edit" link type="primary" size="small"
                  @click.stop="editingQuestion = question">修改判分</el-button>
              </el-tooltip>
            </div>
          </template>
          <div v-if="canGenerateSimilar && question.questionId" class="similar-action">
              <SimilarExercise v-if="canGenerateSimilar && practiceId && question.questionId"
                :key="`${practiceId}:${question.questionId}`" :practice-id="practiceId" :question-id="question.questionId" :disabled="readOnly || !permissions.effective.similarExercise" />
          </div>
          <el-button v-if="permissions.role === ROLE.TEACHER && question.questionId &&
            !permissions.effective.hiddenPages.includes('/exam/question-bank') &&
            !permissions.effective.readOnlyPages.includes('/exam/question-bank')" link type="primary"
            :disabled="readOnly"
            @click="router.push({ name: 'TeacherQuestionBank', query: { practiceId, questionId: question.questionId } })">收藏原题</el-button>
          <template v-if="!question.originalDisplayContent && !question.content?.trim()">
            <QuestionFigures v-if="expandedQuestions.includes(index) && question.questionId && question.cropQuestionId"
              :practice-id="practiceId" :question-id="question.questionId" :count="0" :has-crop="true" original-only />
            <el-button v-else-if="!question.cropQuestionId && practiceId" link type="primary"
              @click="originalPracticeId = practiceId">未取得题目切片，查看原卷</el-button>
          </template>
          <template v-else>
            <QuestionText :content="displayContent(question)" :chemistry="chemistry"
              :practice-id="practiceId" :question-id="question.questionId" :has-crop="Boolean(question.cropQuestionId)" />
            <QuestionFigures v-if="expandedQuestions.includes(index) && question.questionId
                && Number(question.figureCount) === 0
                && (referencesFigure(question.originalDisplayContent || question.content)
                  || referencesTable(question.originalDisplayContent || question.content))"
              :practice-id="practiceId" :question-id="question.questionId" :count="0"
              :has-crop="Boolean(question.cropQuestionId)" :table="referencesTable(question.originalDisplayContent || question.content)" />
          </template>
          <el-descriptions :column="1" border>
            <el-descriptions-item label="难度">{{ difficultyLabel(question) }}</el-descriptions-item>
            <el-descriptions-item label="学生作答"><MathText :chemistry="chemistry" :text="question.studentAnswer || '—'" /></el-descriptions-item>
            <el-descriptions-item v-if="question.correctAnswer" label="标准答案">
              <MathText :chemistry="chemistry" :text="question.correctAnswer" />
            </el-descriptions-item>
            <el-descriptions-item v-if="question.solutionSteps?.length" label="解题步骤">
              <ol class="solution-steps">
                <li v-for="(step, stepIndex) in question.solutionSteps" :key="stepIndex">
                  <MathText :chemistry="chemistry" :text="step" />
                </li>
              </ol>
            </el-descriptions-item>
            <el-descriptions-item v-if="question.knowledgePoints?.length" label="知识点">
              <ul class="knowledge-points">
                <li v-for="point in question.knowledgePoints" :key="point.name">
                  {{ point.name }}<span v-if="masteryLabel(point)">（掌握情况：{{ masteryLabel(point) }}）</span>
                </li>
              </ul>
            </el-descriptions-item>
            <el-descriptions-item v-if="question.feedback" label="批改说明">
              <MathText :chemistry="chemistry" :text="question.feedback" />
            </el-descriptions-item>
            <el-descriptions-item v-if="question.errorReason" label="错因">
              <span class="reason-cell">
                <el-tag v-if="reasonTag(question.errorReason)" size="small" :type="reasonTagType(question.errorReason)">
                  {{ reasonTag(question.errorReason) }}
                </el-tag>
                <MathText v-if="reasonBody(question.errorReason)" :chemistry="chemistry" :text="reasonBody(question.errorReason)" />
              </span>
            </el-descriptions-item>
            <el-descriptions-item v-if="showOcrDiagnostics && question.ocrDiagnostic" label="识别诊断">
              {{ question.ocrDiagnostic }}
            </el-descriptions-item>
            <el-descriptions-item label="试卷切片">
              <el-button v-if="question.cropQuestionId" link type="primary" :disabled="readOnly" @click="openCrop(question)">查看切片</el-button>
              <span v-else>无切片</span>
            </el-descriptions-item>
          </el-descriptions>
        </el-collapse-item>
      </el-collapse>
    </el-card>
    <el-button v-if="result && practiceId" class="original-viewer-trigger" type="primary" round
      aria-haspopup="dialog" :disabled="readOnly" @click="originalPracticeId = practiceId">查看原卷</el-button>
    <ManualGradeDialog v-if="canEditVerdict && !readOnly && editingQuestion" :practice-id="practiceId"
      :question="editingQuestion" :chemistry="chemistry" verdict-only @close="editingQuestion = null" @saved="onVerdictSaved" />
    <PracticeOriginalImages v-model="originalPracticeId" />
    <el-dialog v-model="previewVisible" :title="previewTitle" width="min(90vw, 900px)" @close="clearPreview">
      <div class="crop-preview" v-loading="previewLoading">
        <img v-if="preview && !previewFailed" :src="preview" :alt="previewTitle" @error="previewFailed = true" />
        <el-empty v-else-if="previewFailed" description="切片无法加载或已清理" />
      </div>
      <template #footer>
        <el-button :disabled="readOnly" @click="openOriginalFromCrop">查看原卷</el-button>
        <el-button type="primary" @click="previewVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.result-container { padding: 20px; max-width: 1200px; }
.result-container.has-original-viewer { padding-bottom: calc(80px + env(safe-area-inset-bottom, 0px)); }
.original-viewer-trigger {
  position: fixed;
  right: calc(clamp(14px, 3vw, 36px) + env(safe-area-inset-right, 0px));
  bottom: calc(20px + env(safe-area-inset-bottom, 0px));
  z-index: 20;
  min-height: 44px;
  box-shadow: var(--el-box-shadow-light);
}
.grading-diagnostics li { margin: 0 0 12px; }
.grading-diagnostics small { color: var(--el-text-color-secondary); }
.stat-item { text-align: center; padding: 20px 0; }
.stat-value { font-size: 32px; font-weight: bold; color: #409eff; }
.stat-value.is-correct { color: #33765e; }
.stat-value.is-wrong { color: #c95f53; }
.stat-value.is-blank { color: #bf8a32; }
.stat-value.is-ungraded { color: #7b8590; }
.stat-label { color: #999; font-size: 14px; margin-top: 4px; }
.stat-note { margin: 4px 0 0; color: var(--el-text-color-secondary); font-size: 13px; }
.difficulty-stats { margin-bottom: 24px; }
.similar-action { margin-bottom: 10px; }
.progress-section { margin: 16px 0; padding: 16px; background: var(--el-fill-color-light); border-radius: 8px; }
.progress-text { margin: 8px 0 0; color: var(--el-text-color-secondary); font-size: 14px; }
.progress-hint { margin: 4px 0 0; color: var(--el-color-warning); font-size: 13px; }
.result-header, .question-title { display: flex; align-items: center; gap: 12px; }
.question-edit { margin-left: auto; }
.result-header { justify-content: space-between; }
.crop-preview { min-height: 80px; text-align: center; }
.crop-preview img { max-width: 100%; height: auto; }
.standard-answer {
  padding: 6px 10px;
  border-inline-start: 3px solid #26804f;
  border-radius: 4px;
  background: #eff8f2;
  color: #17663d;
  font-weight: 600;
}
.standard-solution {
  margin: 0;
  padding: 8px 12px 8px 30px;
  border-inline-start: 3px solid #218078;
  border-radius: 4px;
  background: #eef8f7;
  color: #184e49;
}
.standard-solution li + li { margin-top: 6px; }
.standard-solution li::marker { color: #176960; font-weight: 700; }
.knowledge-points { list-style: none; padding: 0; margin: 0; }
.knowledge-points li {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 12px;
  padding: 5px 0;
}
.knowledge-points li + li { border-top: 1px solid var(--el-border-color-lighter); }
.knowledge-points strong { color: var(--el-text-color-primary); overflow-wrap: anywhere; }
.error-reason { color: #9d2929; }
.reason-cell { display: inline-flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.paper-analysis { margin: 24px 0; }
.complexity-row { margin: 14px 0; }
.complexity-heading, .complexity-legend { display: flex; flex-wrap: wrap; justify-content: space-between; gap: 6px 16px; }
.complexity-legend { justify-content: flex-start; font-size: 13px; margin-top: 6px; }
.complexity-legend i { display: inline-block; width: 9px; height: 9px; margin-right: 4px; border-radius: 2px; }
.complexity-bar { height: 12px; display: flex; overflow: hidden; border-radius: 6px; background: #eef1f0; margin-top: 6px; }
.paper-analysis [data-outcome="correct"] { background: #33765e; }
.paper-analysis [data-outcome="wrong"] { background: #c95f53; }
.paper-analysis [data-outcome="blank"] { background: #bf8a32; }
.paper-analysis [data-outcome="uncertain"] { background: #7b8590; }
</style>
