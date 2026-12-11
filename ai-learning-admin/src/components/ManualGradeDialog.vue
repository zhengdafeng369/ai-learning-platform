<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { manualGradingPage, manualGradingPages, submitManualGrading } from '@/api/exam'
import type { GradingPage, QuestionDetail, WebQuestionReview } from '@/api/exam'

const props = defineProps<{ practiceId: string; question: QuestionDetail | null; verdictOnly?: boolean }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const pages = ref<GradingPage[]>([])
const pageId = ref('')
const url = ref('')
const loading = ref(false)
const failed = ref(false)
const saving = ref(false)
const answer = ref('')
const note = ref('')
const blank = ref(false)
const verdict = ref<'correct' | 'wrong' | 'blank' | 'ungraded'>()
const types = ['单选题', '多选题', '判断题', '填空题', '问答题']
const stem = ref('')
const type = ref(types[4]!)
const options = ref<{ label: string; text: string }[]>([])
const standardAnswer = ref('')
const steps = ref('')
const points = ref('')
const complexity = ref<number | null>(null)
const feedback = ref('')
const errorReason = ref('')
const choice = computed(() => type.value === '单选题' || type.value === '多选题')
const isBlank = computed(() => props.verdictOnly ? verdict.value === 'blank' : blank.value)
const score = ref<number>()
const webJson = ref('')
const webReview = ref<WebQuestionReview>()
const maximum = computed(() => props.question?.score ?? webReview.value?.maximum)

function release() {
  if (url.value) URL.revokeObjectURL(url.value)
  url.value = ''
}

watch(() => [props.practiceId, props.question] as const, async ([id, question], _, onCleanup) => {
  pages.value = []
  pageId.value = ''
  failed.value = false
  if (!question) return
  answer.value = question.studentAnswer || ''
  note.value = ''
  blank.value = false
  const status = question.gradeStatus
  verdict.value = status === 'correct' || status === 'wrong' || status === 'blank' || status === 'ungraded' ? status : undefined
  const printed = question.content || ''
  options.value = [...printed.matchAll(/^【选项】\s*([A-H])[.．、:]\s*(.*)$/gm)]
    .map(match => ({ label: match[1]!, text: match[2]! }))
  stem.value = printed.replace(/^【选项】.*$/gm, '').trim()
  type.value = types[Number(question.type) - 1] ?? (options.value.length ? types[0]! : types[4]!)
  standardAnswer.value = question.correctAnswer || ''
  steps.value = (question.solutionSteps || []).join('\n')
  points.value = (question.knowledgePoints || []).map(point => point.name).join('\n')
  complexity.value = Number(question.cognitiveComplexity) || null
  feedback.value = question.feedback || ''
  errorReason.value = question.errorReason || ''
  score.value = undefined
  webJson.value = ''
  webReview.value = undefined
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const response = await manualGradingPages(id, controller.signal)
    if (!controller.signal.aborted) {
      pages.value = response.data
      pageId.value = pages.value[0]?.id || ''
    }
  } catch { if (!controller.signal.aborted) failed.value = true }
}, { immediate: true })

watch(() => [props.practiceId, props.question, pageId.value] as const, async ([practice, question, id], _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  release()
  if (!question || !id) { loading.value = false; return }
  failed.value = false
  loading.value = true
  try {
    const file = await manualGradingPage(practice, id, controller.signal)
    if (!controller.signal.aborted) url.value = URL.createObjectURL(file)
  } catch { if (!controller.signal.aborted) failed.value = true }
  finally { if (!controller.signal.aborted) loading.value = false }
})

watch(blank, value => { if (value) score.value = 0 })
onUnmounted(release)
const valid = computed(() => Boolean(note.value.trim()) && (isBlank.value || verdict.value === 'ungraded' || Boolean(answer.value.trim()))
  && (props.verdictOnly ? verdict.value != null && Boolean(stem.value.trim()) && (!choice.value || options.value.filter(option => option.text.trim()).length >= 2) : (maximum.value != null && score.value != null && score.value >= 0
    && score.value <= maximum.value)))

function addOption() {
  const label = [...'ABCDEFGH'].find(letter => !options.value.some(option => option.label === letter))
  if (label) options.value.push({ label, text: '' })
}

async function copyPrompt() {
  const number = Number(props.question?.questionNo)
  const prompt = `请仅根据我附上的原卷和必要的答题卡，复核第 ${number} 题。先校对原图中的印刷题号、完整题干、符号和选项，再抄录学生实际作答并独立解题。选项必须保留原图顺序与字母。不要把标准答案当成学生作答。不能确认时 complete 必须为 false。只有原图标明分值时填写满分。返回单个 JSON 对象：
{"complete":true,"number":${number},"content":"题干","type":"选择题/多选题/判断题/填空题/问答题","options":[{"label":"A","text":"选项原文"}],"student_answer":"学生作答","standard_answer":"标准答案","score":null,"student_score":null,"grade_status":"correct/wrong/blank/ungraded","solution_steps":["解析步骤"],"knowledge_points":[{"name":"知识点"}],"error_reason":"判分依据"}。非选择题 options 用空数组。仅确认无笔迹或答题卡留空时使用 blank。`
  try {
    await navigator.clipboard.writeText(prompt)
    ElMessage.success('已复制复核请求')
  } catch { ElMessage.error('无法使用剪贴板') }
}

function importWebResult() {
  webReview.value = undefined
  try {
    const data = JSON.parse(webJson.value.trim().replace(/^```(?:json)?\s*|\s*```$/gi, ''))
    if (data.complete !== true || data.number !== Number(props.question?.questionNo)
      || !['correct', 'wrong', 'blank'].includes(data.grade_status)
      || typeof data.content !== 'string' || !data.content.trim()
      || typeof data.type !== 'string'
      || typeof data.standard_answer !== 'string' || !data.standard_answer.trim()
      || typeof data.student_answer !== 'string'
      || !Array.isArray(data.options)
      || !Array.isArray(data.solution_steps) || !data.solution_steps.every((line: unknown) => typeof line === 'string')
      || !Array.isArray(data.knowledge_points)
      || !data.knowledge_points.every((point: { name?: unknown }) => typeof point?.name === 'string')) {
      throw new Error()
    }
    webReview.value = {
      questionNo: data.number, stem: data.content, type: data.type, options: data.options,
      standardAnswer: data.standard_answer, solutionSteps: data.solution_steps,
      knowledgePoints: data.knowledge_points.map((point: { name: string }) => point.name),
      maximum: Number.isFinite(data.score) ? data.score : null,
    }
    blank.value = data.grade_status === 'blank'
    answer.value = blank.value ? '' : data.student_answer
    score.value = blank.value ? 0 : Number.isFinite(data.student_score) ? data.student_score : undefined
    note.value = typeof data.error_reason === 'string' && data.error_reason.trim()
      ? data.error_reason.slice(0, 500) : '已按原图核对千问复核结果'
    ElMessage.success('已导入草稿，请核对原图与得分后提交')
  } catch {
    ElMessage.error('结果不完整、题号不符或 JSON 格式错误')
  }
}

async function submit() {
  const practice = props.practiceId
  const id = props.question?.questionId
  if (!id || !valid.value || saving.value) return
  saving.value = true
  try {
    await submitManualGrading(practice, id, {
      studentAnswer: isBlank.value ? '' : answer.value.trim(), note: note.value.trim(),
      ...(props.verdictOnly ? {
        verdict: verdict.value, complexity: complexity.value, feedback: feedback.value.trim(),
        errorReason: errorReason.value.trim(),
        webReview: {
          questionNo: Number(props.question?.questionNo), stem: stem.value.trim(), type: type.value,
          options: choice.value ? options.value.filter(option => option.text.trim()) : [],
          standardAnswer: standardAnswer.value.trim(), solutionSteps: steps.value.split('\n').map(s => s.trim()).filter(Boolean),
          knowledgePoints: points.value.split('\n').map(s => s.trim()).filter(Boolean), maximum: null,
        },
      }
        : { score: score.value, blank: blank.value, webReview: webReview.value }),
    })
    if (props.practiceId !== practice || props.question?.questionId !== id) return
    ElMessage.success('人工判分已保存')
    emit('saved')
  } catch { /* 请求层处理错误 */ }
  finally { saving.value = false }
}
</script>

<template>
  <el-dialog :model-value="Boolean(question)" :close-on-click-modal="false"
    :show-close="!saving" :close-on-press-escape="!saving" width="min(96vw, 1080px)"
    :title="`第 ${question?.questionNo ?? ''} 题修改批改结果`" @update:model-value="(value: boolean) => { if (!value) emit('close') }">
    <div v-if="question" class="manual-grade">
      <section>
        <el-select v-model="pageId" placeholder="选择试卷或答题卡原图" aria-label="原图页码">
          <el-option v-for="page in pages" :key="page.id" :value="page.id"
            :label="`${page.imageType === 2 ? '答题卡' : '试卷'}原图 · 第 ${pages.filter(item => item.imageType === page.imageType).findIndex(item => item.id === page.id) + 1} 页`" />
        </el-select>
        <div class="manual-original" v-loading="loading">
          <el-image v-if="url" :src="url" :preview-src-list="[url]" preview-teleported fit="contain" alt="试卷原图" />
          <el-empty v-else-if="failed" description="原图无法加载" />
        </div>
      </section>
      <el-form label-position="top" :disabled="saving">
        <el-form-item v-if="!verdictOnly" label="千问网页版复核">
          <el-space wrap>
            <el-button @click="copyPrompt">复制复核请求</el-button>
            <el-link href="https://www.qianwen.com/" target="_blank" rel="noopener noreferrer">打开千问网页版</el-link>
          </el-space>
          <p>在千问上传对应原图，再粘贴返回的 JSON。</p>
          <el-input v-model="webJson" type="textarea" :rows="3" aria-label="千问复核 JSON" />
          <el-button :disabled="!webJson.trim()" @click="importWebResult">导入复核草稿</el-button>
        </el-form-item>
        <section v-if="webReview" aria-label="待确认的千问复核内容">
          <p>{{ webReview.stem }}</p>
          <p v-for="option in webReview.options" :key="option.label">{{ option.label }}. {{ option.text }}</p>
          <p>标准答案 {{ webReview.standardAnswer }}</p>
          <ol><li v-for="(step, index) in webReview.solutionSteps" :key="index">{{ step }}</li></ol>
        </section>
        <template v-if="verdictOnly">
          <el-form-item label="题干"><el-input v-model="stem" type="textarea" :rows="5" maxlength="16000" /></el-form-item>
          <el-form-item label="题型">
            <el-select v-model="type"><el-option v-for="kind in types" :key="kind" :label="kind" :value="kind" /></el-select>
          </el-form-item>
          <el-form-item v-if="choice" label="选项">
            <div class="manual-options">
              <el-input v-for="option in options" :key="option.label" v-model="option.text" maxlength="2000">
                <template #prepend>{{ option.label }}</template>
              </el-input>
              <el-button v-if="options.length < 8" @click="addOption">添加选项</el-button>
            </div>
          </el-form-item>
          <el-form-item label="标准答案"><el-input v-model="standardAnswer" type="textarea" maxlength="500" /></el-form-item>
          <el-form-item label="解题步骤（每行一步）"><el-input v-model="steps" type="textarea" :rows="4" /></el-form-item>
          <el-form-item label="知识点（每行一个）"><el-input v-model="points" type="textarea" /></el-form-item>
          <el-form-item label="题目复杂度">
            <el-select v-model="complexity" clearable :empty-values="[null, undefined]" :value-on-clear="null">
              <el-option label="低 · 直接应用" :value="1" />
              <el-option label="中 · 变形" :value="2" />
              <el-option label="高 · 拓展" :value="3" />
            </el-select>
          </el-form-item>
          <el-form-item label="错因"><el-input v-model="errorReason" type="textarea" maxlength="200" /></el-form-item>
          <el-form-item label="学习反馈"><el-input v-model="feedback" type="textarea" maxlength="2000" /></el-form-item>
        </template>
        <el-form-item v-if="verdictOnly" label="判定">
          <el-radio-group v-model="verdict">
            <el-radio label="correct">答对</el-radio>
            <el-radio label="wrong">答错</el-radio>
            <el-radio label="blank">未作答（计错）</el-radio>
            <el-radio label="ungraded">暂无法判定</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="确认的学生作答">
          <el-input v-model="answer" type="textarea" :rows="4" maxlength="1000" :disabled="isBlank" />
          <el-checkbox v-if="!verdictOnly" v-model="blank">确认未作答</el-checkbox>
        </el-form-item>
        <el-form-item v-if="!verdictOnly" :label="`单题得分（满分 ${maximum ?? '待确认'}）`">
          <el-input-number v-model="score" :min="0" :max="maximum ?? 0" :precision="2" :disabled="blank" />
        </el-form-item>
        <el-form-item label="判分依据">
          <el-input v-model="note" type="textarea" :rows="3" maxlength="500" show-word-limit />
        </el-form-item>
        <el-button type="primary" :disabled="!valid" :loading="saving" @click="submit">保存修改</el-button>
      </el-form>
    </div>
  </el-dialog>
</template>

<style scoped>
.manual-grade { display: grid; grid-template-columns: minmax(0, 3fr) minmax(260px, 2fr); gap: 20px; }
.manual-options { display: grid; gap: 8px; width: 100%; }
.manual-original { min-height: 100px; margin-top: 12px; }
.manual-original :deep(.el-image) { width: 100%; max-height: 62vh; }
@media (max-width: 740px) { .manual-grade { grid-template-columns: minmax(0, 1fr); } }
</style>
