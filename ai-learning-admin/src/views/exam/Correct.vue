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
let recognitionTimer: ReturnType<typeof setTimeout> | undefined
let activeView = true

async function refreshRecognition(id: string) {
  const response = await practiceResult(id)
  if (id === practiceId.value && response.data) result.value = response.data
}

function scheduleRecognitionRefresh() {
  clearTimeout(recognitionTimer)
  if (!activeView || !pendingRecognition.value || !practiceId.value) return
  const id = practiceId.value
  recognitionTimer = setTimeout(async () => {
    try { await refreshRecognition(id) } catch { /* Allow a transient request failure. */ }
    if (id === practiceId.value) scheduleRecognitionRefresh()
  }, 3000)
}

watch([pendingRecognition, practiceId], scheduleRecognitionRefresh)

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

function masteryTag(level: string): 'success' | 'warning' | 'danger' | 'info' {
  if (level === '熟练掌握' || level === '基本掌握') return 'success'
  if (level === '部分掌握') return 'warning'
  if (level === '未掌握') return 'danger'
  return 'info'
}

function questionStatus(question: QuestionDetail) {
  if (question.gradeStatus === 'blank') return '未作答'
  if (showGradingDiagnostics.value && gradingOverview.value.blocked && question.gradeStatus === 'wrong'
      && question.gradingIssues?.some(issue => issue.step === '学生作答识别')) return '暂无法判定'
  if (question.isCorrect === false && (!question.studentAnswer?.trim()
      || question.studentAnswer.trim() === '未作答'
      || ['未识别到完整有效作答', '未作答'].includes(question.errorReason?.trim()))) return '暂无法判定'
  if (question.gradeStatus === 'ungraded' || question.isCorrect == null) return '暂无法判定'
  return question.isCorrect ? '正确' : '错误'
}

const complexityLabels = {
  1: '低复杂度 · 直接应用',
  2: '中复杂度 · 变形',
  3: '高复杂度 · 拓展'
}
function complexityLevel(question: QuestionDetail): keyof typeof complexityLabels | undefined {
  const level = Number(question.cognitiveComplexity)
  if (level === 1 || level === 2 || level === 3) return level
}
function complexityLabel(question: QuestionDetail) {
  const level = complexityLevel(question)
  return level ? complexityLabels[level]
    : question.content?.trim() ? '复杂度待标记' : '复杂度待标记 · 题干缺失'
}
const counts = () => ({ correct: 0, wrong: 0, blank: 0, uncertain: 0 })
type Counts = ReturnType<typeof counts>
const paperAnalysis = computed(() => {
  const levels = ([1, 2, 3] as const).map(level => ({ level, ...counts() }))
  const totals = counts()
  let unclassified = 0
  for (const question of result.value?.questions ?? []) {
    const status = questionStatus(question)
    const outcome = status === '正确' ? 'correct' : status === '未作答' ? 'blank'
      : status === '错误' ? 'wrong' : 'uncertain'
    totals[outcome]++
    const level = complexityLevel(question)
    const complexity = levels.find(row => row.level === level)
    if (complexity) complexity[outcome]++
    else unclassified++
  }
  return { levels, totals, unclassified }
})
const outcomes = [
  { key: 'correct', label: '答对' },
  { key: 'wrong', label: '答错' },
  { key: 'blank', label: '未作答（计错）' },
  { key: 'uncertain', label: '暂无法判定' }
] as const
const assessedCount = (row: Counts) => row.correct + row.wrong + row.blank
function accuracy(row: Counts) {
  const total = assessedCount(row)
  return total ? `${Math.round(100 * row.correct / total)}%（${row.correct}/${total}）` : '—'
}
const barPercent = (count: number) => 100 * count / (result.value?.questions.length || 1) + '%'

onUnmounted(() => { activeView = false; clearPreview(); clearTimeout(recognitionTimer) })
</script>

<template>
  <div class="result-container" :class="{ 'has-original-viewer': result }" v-loading="loading">
    <div class="result-header">
      <h2>批改结果</h2>
      <div>
        <el-button @click="returnToList">{{ listRoute === 'ExamRecord' ? '返回批改记录' : '返回学情报告' }}</el-button>
      </div>
    </div>
    <el-empty v-if="!loading && !result" :description="loadFailed ? '无法加载批改结果' : '暂无批改结果'" />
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
    <el-alert v-if="paperAnalysis.totals.uncertain" type="warning" :closable="false"
      :title="`已判定 ${paperAnalysis.totals.correct + paperAnalysis.totals.wrong + paperAnalysis.totals.blank} / ${gradingOverview.total} 题，其余暂无法判定`" />
    <el-card v-if="showGradingDiagnostics && gradingIssueGroups.length" class="grading-diagnostics">
      <template #header>为什么没有正常批改</template>
      <el-alert v-if="gradingOverview.blocked" type="error" :closable="false"
        title="问题出在识别阶段，系统无法可靠判断这份试卷的对错">
        <p>系统建立了 {{ gradingOverview.total }} 条题目记录，其中 {{ gradingOverview.withoutStem }} 条没有题干，整卷只读到 {{ gradingOverview.withAnswer }} 条学生作答。</p>
        <p v-if="gradingOverview.countedBlankAsWrong">旧批改把 {{ gradingOverview.countedBlankAsWrong }} 条未读到作答的记录当成未答并判错。这些记录在管理员详情中显示为「暂无法判定」。</p>
      </el-alert>
      <ul>
        <li v-for="group in gradingIssueGroups" :key="JSON.stringify([group.step, group.reason])">
          <strong>{{ group.step }} · {{ group.numbers.length }} 题</strong>
          <div>{{ group.reason }}</div>
          <small>题号 {{ group.numbers.join('、') }}</small>
        </li>
      </ul>
    </el-card>
    <el-card v-loading="loading" v-if="result">
      <el-row :gutter="24">
        <el-col v-for="outcome in outcomes" :key="outcome.key" :xs="12" :sm="6">
          <div class="stat-item">
            <div class="stat-value">{{ paperAnalysis.totals[outcome.key] }}</div>
            <div class="stat-label">{{ outcome.label }}</div>
          </div>
        </el-col>
      </el-row>
      <p>整卷 {{ result.questions.length }} 题 · 正确率 {{ accuracy(paperAnalysis.totals) }}</p>

      <section v-if="result.questions.length" class="paper-analysis">
        <h3>按题目难度统计</h3>
        <p>条幅长度表示该档题数占整卷的比例。正确率按已判定题计算，未作答计错。</p>
        <p v-if="paperAnalysis.unclassified === result.questions.length">这份记录还没有可用的复杂度标记。</p>
        <div v-for="row in (paperAnalysis.unclassified < result.questions.length ? paperAnalysis.levels : [])" :key="row.level" class="complexity-row">
          <div class="complexity-heading">
            <strong>{{ complexityLabels[row.level] }}</strong>
            <span>共 {{ assessedCount(row) + row.uncertain }} 题 · 已判定 {{ assessedCount(row) }} 题 · 正确率 {{ accuracy(row) }}</span>
          </div>
          <div class="complexity-bar" aria-hidden="true">
            <span v-for="outcome in outcomes" :key="outcome.key" :data-outcome="outcome.key"
                  :style="{ width: barPercent(row[outcome.key]) }" />
          </div>
          <div class="complexity-legend">
            <span v-for="outcome in outcomes" :key="outcome.key">
              <i :data-outcome="outcome.key" aria-hidden="true" />{{ outcome.label }} {{ row[outcome.key] }}
            </span>
          </div>
        </div>
        <p v-if="paperAnalysis.unclassified">未标记复杂度 {{ paperAnalysis.unclassified }} 题。</p>
      </section>
      <h3>逐题详情</h3>
      <p v-if="canEditVerdict && route.query.edit === '1'">在要更正的题号旁点击「修改批改结果」。</p>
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
              <el-tag effect="plain" size="small">
                {{ complexityLabel(question) }}
              </el-tag>
              <el-tag size="small" :type="questionStatus(question) === '正确' ? 'success' : questionStatus(question) === '错误' ? 'danger' : 'info'">
                {{ questionStatus(question) === '未作答' ? '未作答（计错）' : questionStatus(question) }}
              </el-tag>
              <el-button v-if="canEditVerdict && question.questionId" link type="primary"
                @click.stop="editingQuestion = question">修改批改结果</el-button>
            </div>
          </template>
          <div v-if="canGenerateSimilar && question.questionId" class="similar-action">
              <SimilarExercise v-if="canGenerateSimilar && practiceId && question.questionId"
                :key="`${practiceId}:${question.questionId}`" :practice-id="practiceId" :question-id="question.questionId" :disabled="!permissions.effective.similarExercise" />
          </div>
          <el-button v-if="permissions.role === ROLE.TEACHER && question.questionId &&
            !permissions.effective.hiddenPages.includes('/exam/question-bank') &&
            !permissions.effective.readOnlyPages.includes('/exam/question-bank')" link type="primary"
            @click="router.push({ name: 'TeacherQuestionBank', query: { practiceId, questionId: question.questionId } })">收藏原题</el-button>
          <template v-if="(useOriginalQuestion || !question.content?.trim()) && !question.originalDisplayContent">
            <QuestionFigures v-if="expandedQuestions.includes(index) && question.questionId && question.cropQuestionId"
              :practice-id="practiceId" :question-id="question.questionId" :count="0" :has-crop="true" original-only />
            <el-button v-else-if="!question.cropQuestionId && practiceId" link type="primary"
              @click="originalPracticeId = practiceId">未取得题目切片，查看原卷</el-button>
          </template>
          <template v-else>
            <QuestionText :content="question.originalDisplayContent || question.content" :chemistry="chemistry"
              :practice-id="practiceId" :question-id="question.questionId" :has-crop="Boolean(question.cropQuestionId)" />
            <QuestionFigures v-if="expandedQuestions.includes(index) && question.questionId
                && (Number(question.figureCount) > 0 || referencesFigure(question.originalDisplayContent || question.content)
                  || referencesTable(question.originalDisplayContent || question.content))"
              :practice-id="practiceId" :question-id="question.questionId" :count="Number(question.figureCount) || 0"
              :has-crop="Boolean(question.cropQuestionId)" :table="referencesTable(question.originalDisplayContent || question.content)" />
          </template>
          <el-descriptions :column="1" border>
            <el-descriptions-item label="作答"><MathText :chemistry="chemistry" :text="question.studentAnswer || '—'" /></el-descriptions-item>
            <el-descriptions-item label="标准答案">
              <div v-if="question.correctAnswer" class="standard-answer"><MathText :chemistry="chemistry" :text="question.correctAnswer" /></div>
              <span v-else>—</span>
            </el-descriptions-item>
            <el-descriptions-item label="考查知识点">
              <ul v-if="question.knowledgePoints?.length" class="knowledge-points">
                <li v-for="point in question.knowledgePoints" :key="point.name">
                  <strong>{{ point.name }}</strong>
                  <el-tag v-if="point.masteryLevel" :type="masteryTag(point.masteryLevel)" size="small">
                    {{ point.masteryLevel }}
                  </el-tag>
                </li>
              </ul>
              <strong v-else-if="question.knowledgePoint">{{ question.knowledgePoint }}</strong>
              <span v-else>—</span>
            </el-descriptions-item>
            <el-descriptions-item v-if="question.knowledgePoints?.some(point => ['未掌握', '部分掌握'].includes(point.masteryLevel || ''))" label="待巩固">
              {{ question.knowledgePoints.filter(point => ['未掌握', '部分掌握'].includes(point.masteryLevel || '')).map(point => point.name).join('、') }}
            </el-descriptions-item>
            <el-descriptions-item v-if="question.solutionSteps?.length" label="标准解题步骤">
              <ol class="standard-solution">
                <li v-for="(step, stepIndex) in question.solutionSteps" :key="stepIndex"><MathText :chemistry="chemistry" :text="step" /></li>
              </ol>
            </el-descriptions-item>
            <el-descriptions-item v-if="question.feedback && question.gradeStatus !== 'ungraded'" label="学习建议"><MathText :chemistry="chemistry" :text="question.feedback" /></el-descriptions-item>
            <el-descriptions-item v-if="questionStatus(question) === '未作答'" label="判定">未作答，计为错误。本题相关知识点未展示掌握。</el-descriptions-item>
            <el-descriptions-item v-if="question.errorReason && questionStatus(question) === '错误'" label="错因"><div class="error-reason"><MathText :chemistry="chemistry" :text="question.errorReason" /></div></el-descriptions-item>
            <el-descriptions-item v-if="showGradingDiagnostics && question.gradingIssues?.length" label="未完成批改的环节">
              <ul class="knowledge-points">
                <li v-for="issue in question.gradingIssues" :key="issue.step">
                  <strong>{{ issue.step }}</strong> · {{ issue.reason }}
                </li>
              </ul>
            </el-descriptions-item>
            <el-descriptions-item v-if="showOcrDiagnostics && question.ocrDiagnostic && !question.gradingIssues?.length" label="识别诊断">
              {{ question.ocrDiagnostic }}
            </el-descriptions-item>
            <el-descriptions-item label="试卷切片">
              <el-button v-if="question.cropQuestionId" link type="primary" @click="openCrop(question)">查看切片</el-button>
              <span v-else>无切片</span>
            </el-descriptions-item>
          </el-descriptions>
        </el-collapse-item>
      </el-collapse>
    </el-card>
    <el-button v-if="result && practiceId" class="original-viewer-trigger" type="primary" round
      aria-haspopup="dialog" @click="originalPracticeId = practiceId">查看原卷</el-button>
    <ManualGradeDialog v-if="canEditVerdict && editingQuestion" :practice-id="practiceId"
      :question="editingQuestion" verdict-only @close="editingQuestion = null" @saved="onVerdictSaved" />
    <PracticeOriginalImages v-model="originalPracticeId" />
    <el-dialog v-model="previewVisible" :title="previewTitle" width="min(90vw, 900px)" @close="clearPreview">
      <div class="crop-preview" v-loading="previewLoading">
        <img v-if="preview && !previewFailed" :src="preview" :alt="previewTitle" @error="previewFailed = true" />
        <el-empty v-else-if="previewFailed" description="切片无法加载或已清理" />
      </div>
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
.stat-label { color: #999; font-size: 14px; margin-top: 4px; }
.similar-action { margin-bottom: 10px; }
.result-header, .question-title { display: flex; align-items: center; gap: 12px; }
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
