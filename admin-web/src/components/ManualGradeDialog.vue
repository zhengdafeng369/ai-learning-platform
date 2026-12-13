<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { manualGradingPage, manualGradingPages, practiceQuestionCrop, submitManualGrading } from '@/api/exam'
import type { GradingPage, QuestionDetail, WebQuestionReview } from '@/api/exam'
import MathText from '@/components/MathText.vue'
import QuestionFigures from '@/components/QuestionFigures.vue'
import QuestionText from '@/components/QuestionText.vue'
import { cleanFigureNoise, withFigureMarkers } from '@/utils/questionDisplay'
import { reasonBody, reasonTag, reasonTags } from '@/utils/errorReason'

const props = defineProps<{ practiceId: string; question: QuestionDetail | null; verdictOnly?: boolean; chemistry?: boolean }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const pages = ref<GradingPage[]>([])
const pageId = ref('')
const url = ref('')
const cropUrl = ref('')
const cropLoading = ref(false)
const cropFailed = ref(false)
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
const errorTag = ref('')
const choice = computed(() => type.value === '单选题' || type.value === '多选题')
const isBlank = computed(() => props.verdictOnly ? verdict.value === 'blank' : blank.value)
const score = ref<number>()
const webJson = ref('')
const webReview = ref<WebQuestionReview>()
const formatView = ref(true)
const editingField = ref<'stem' | 'options' | 'answer' | 'steps' | ''>('')
const figureMarkerAt = ref<number | null>(null)
const maximum = computed(() => props.question?.score ?? webReview.value?.maximum)
const composedReason = computed(() => {
  if (verdict.value === 'correct') return ''
  const tag = errorTag.value ? `【${errorTag.value}】` : ''
  return `${tag}${errorReason.value.trim()}`.slice(0, 200)
})
const stepLines = computed(() => steps.value.split('\n').map(line => line.trim()).filter(Boolean))
const figureCount = computed(() => Number(props.question?.figureCount) || 0)
const figureQuestionId = computed(() => props.question?.cropQuestionId || props.question?.questionId || '')

// 预览时把配图放回题干中原来的位置（被清掉的噪声处），没有噪声则放在首次提到图形的段落之后。
const previewStem = computed(() => {
  if (!figureCount.value || !figureQuestionId.value || stem.value.includes('[[structure:')) return stem.value
  return withFigureMarkers(stem.value, figureCount.value, figureMarkerAt.value)
})

function release() {
  if (url.value) URL.revokeObjectURL(url.value)
  url.value = ''
}

function releaseCrop() {
  if (cropUrl.value) URL.revokeObjectURL(cropUrl.value)
  cropUrl.value = ''
}

// 优先显示本题切片，避免一打开弹窗只看到整卷第一页。
watch(() => [props.practiceId, props.question] as const, async ([id, question], _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => { controller.abort(); releaseCrop() })
  releaseCrop()
  cropFailed.value = false
  cropLoading.value = false
  if (!question?.cropQuestionId) return
  cropLoading.value = true
  try {
    const file = await practiceQuestionCrop(id, question.cropQuestionId, undefined, controller.signal)
    if (!controller.signal.aborted) cropUrl.value = URL.createObjectURL(file)
  } catch {
    if (!controller.signal.aborted) {
      cropFailed.value = true
      pageId.value = pages.value[0]?.id || ''
    }
  } finally {
    if (!controller.signal.aborted) cropLoading.value = false
  }
}, { immediate: true })

watch(() => [props.practiceId, props.question] as const, async ([id, question], _, onCleanup) => {
  pages.value = []
  pageId.value = ''
  failed.value = false
  formatView.value = true
  if (!question) return
  answer.value = question.studentAnswer || ''
  note.value = ''
  blank.value = false
  const status = question.gradeStatus
  verdict.value = status === 'correct' || status === 'wrong' || status === 'blank' || status === 'ungraded' ? status : undefined
  const printed = question.content || ''
  options.value = [...printed.matchAll(/^【选项】\s*([A-H])[.．、:]\s*(.*)$/gm)]
    .map(match => ({ label: match[1]!, text: match[2]! }))
  editingField.value = ''
  figureMarkerAt.value = null
  let stemText = printed.replace(/^【选项】.*$/gm, '').trim()
  if (figureCount.value > 0 && !stemText.includes('[[structure:')) {
    const cleaned = cleanFigureNoise(stemText)
    stemText = cleaned.text
    figureMarkerAt.value = cleaned.markerAt
  }
  stem.value = stemText
  type.value = types[Number(question.type) - 1] ?? (options.value.length ? types[0]! : types[4]!)
  standardAnswer.value = question.correctAnswer || ''
  steps.value = (question.solutionSteps || []).join('\n')
  points.value = (question.knowledgePoints || []).map(point => point.name).join('\n')
  complexity.value = Number(question.cognitiveComplexity) || null
  feedback.value = question.feedback || ''
  errorTag.value = reasonTag(question.errorReason)
  errorReason.value = reasonBody(question.errorReason)
  score.value = undefined
  webJson.value = ''
  webReview.value = undefined
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const response = await manualGradingPages(id, controller.signal)
    if (!controller.signal.aborted) {
      pages.value = response.data
      if (!question.cropQuestionId || cropFailed.value) pageId.value = pages.value[0]?.id || ''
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
onUnmounted(() => { release(); releaseCrop() })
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
        errorReason: composedReason.value,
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
        <div class="image-heading">
          <strong>{{ cropUrl ? '本题切片' : '试卷原图' }}</strong>
          <el-select v-model="pageId" clearable placeholder="查看整页原图（可选）" aria-label="原图页码">
            <el-option v-for="page in pages" :key="page.id" :value="page.id"
              :label="`${page.imageType === 2 ? '答题卡' : '试卷'}原图 · 第 ${pages.filter(item => item.imageType === page.imageType).findIndex(item => item.id === page.id) + 1} 页`" />
          </el-select>
        </div>
        <div class="manual-original" v-loading="cropLoading || loading">
          <el-image v-if="cropUrl" :src="cropUrl" :preview-src-list="[cropUrl]" preview-teleported fit="contain" alt="本题切片" />
          <el-image v-else-if="url" :src="url" :preview-src-list="[url]" preview-teleported fit="contain" alt="试卷原图" />
          <el-empty v-else-if="cropFailed || failed" description="原图无法加载" />
        </div>
        <small class="image-tip">默认显示本题切片；需要核对整页时可从上方选择原图。</small>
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
          <!-- 默认显示格式化后的题目文字，点击内容即可回到可编辑状态 -->
          <div class="format-switch">
            <span>题目内容显示（点击内容可直接修改）</span>
            <el-switch v-model="formatView" active-text="格式预览" inactive-text="编辑源码" />
          </div>
          <el-form-item>
            <template #label>
              <span>题干</span>
              <el-button v-if="formatView" link type="primary" size="small" class="field-edit"
                @click="editingField = editingField === 'stem' ? '' : 'stem'">{{ editingField === 'stem' ? '完成' : '编辑' }}</el-button>
            </template>
            <template v-if="formatView">
              <el-input v-if="editingField === 'stem'" v-model="stem" type="textarea" :rows="6" maxlength="16000" />
              <div v-else class="rendered-field preview-stem" title="点击修改题干" @click="editingField = 'stem'">
                <QuestionText :content="previewStem" :chemistry="chemistry" :practice-id="practiceId"
                  :question-id="figureQuestionId" :has-crop="Boolean(question?.cropQuestionId)" />
              </div>
              <div v-if="editingField === 'stem'" class="edit-actions">
                <el-button link type="primary" size="small" @click="editingField = ''">完成编辑</el-button>
              </div>
            </template>
            <template v-else>
              <el-input v-model="stem" type="textarea" :rows="5" maxlength="16000" />
              <div v-if="stem.trim()" class="format-preview">
                <span class="preview-label">格式预览</span>
                <MathText :chemistry="chemistry" :text="stem" />
              </div>
            </template>
          </el-form-item>
          <!-- 图形解析产生的文字错误无法可靠还原，编辑源码时直接给出原卷图形切片供核对 -->
          <el-form-item v-if="!formatView && figureCount > 0 && figureQuestionId" label="图形切片">
            <QuestionFigures :practice-id="practiceId" :question-id="figureQuestionId" :count="figureCount"
              :has-crop="Boolean(question?.cropQuestionId)" />
          </el-form-item>
          <el-form-item label="题型">
            <el-select v-model="type"><el-option v-for="kind in types" :key="kind" :label="kind" :value="kind" /></el-select>
          </el-form-item>
          <el-form-item v-if="choice">
            <template #label>
              <span>选项</span>
              <el-button v-if="formatView" link type="primary" size="small" class="field-edit"
                @click="editingField = editingField === 'options' ? '' : 'options'">{{ editingField === 'options' ? '完成' : '编辑' }}</el-button>
            </template>
            <template v-if="formatView">
              <ul v-if="editingField !== 'options'" class="rendered-options rendered-field" title="点击修改选项"
                @click="editingField = 'options'">
                <li v-for="option in options" :key="option.label">
                  <strong>{{ option.label }}.</strong> <MathText :chemistry="chemistry" :text="option.text || '—'" />
                </li>
              </ul>
              <template v-else>
                <div class="manual-options">
                  <el-input v-for="option in options" :key="option.label" v-model="option.text" maxlength="2000">
                    <template #prepend>{{ option.label }}</template>
                  </el-input>
                  <el-button v-if="options.length < 8" @click="addOption">添加选项</el-button>
                </div>
                <div class="edit-actions">
                  <el-button link type="primary" size="small" @click="editingField = ''">完成编辑</el-button>
                </div>
              </template>
            </template>
            <template v-else>
              <div class="manual-options">
                <el-input v-for="option in options" :key="option.label" v-model="option.text" maxlength="2000">
                  <template #prepend>{{ option.label }}</template>
                </el-input>
                <el-button v-if="options.length < 8" @click="addOption">添加选项</el-button>
              </div>
              <div v-if="options.some(option => option.text.trim())" class="format-preview">
                <span class="preview-label">格式预览</span>
                <p v-for="option in options.filter(item => item.text.trim())" :key="option.label">
                  <strong>{{ option.label }}.</strong> <MathText :chemistry="chemistry" :text="option.text" />
                </p>
              </div>
            </template>
          </el-form-item>
          <el-form-item>
            <template #label>
              <span>标准答案</span>
              <el-button v-if="formatView" link type="primary" size="small" class="field-edit"
                @click="editingField = editingField === 'answer' ? '' : 'answer'">{{ editingField === 'answer' ? '完成' : '编辑' }}</el-button>
            </template>
            <template v-if="formatView">
              <el-input v-if="editingField === 'answer'" v-model="standardAnswer" type="textarea" maxlength="500" />
              <div v-else class="rendered-field" title="点击修改标准答案" @click="editingField = 'answer'">
                <MathText :chemistry="chemistry" :text="standardAnswer || '—'" />
              </div>
              <div v-if="editingField === 'answer'" class="edit-actions">
                <el-button link type="primary" size="small" @click="editingField = ''">完成编辑</el-button>
              </div>
            </template>
            <template v-else>
              <el-input v-model="standardAnswer" type="textarea" maxlength="500" />
              <div v-if="standardAnswer.trim()" class="format-preview">
                <span class="preview-label">格式预览</span>
                <MathText :chemistry="chemistry" :text="standardAnswer" />
              </div>
            </template>
          </el-form-item>
          <el-form-item>
            <template #label>
              <span>解题步骤（每行一步）</span>
              <el-button v-if="formatView" link type="primary" size="small" class="field-edit"
                @click="editingField = editingField === 'steps' ? '' : 'steps'">{{ editingField === 'steps' ? '完成' : '编辑' }}</el-button>
            </template>
            <template v-if="formatView">
              <el-input v-if="editingField === 'steps'" v-model="steps" type="textarea" :rows="5" />
              <ol v-else class="rendered-field preview-steps" title="点击修改解题步骤" @click="editingField = 'steps'">
                <li v-for="(line, index) in stepLines" :key="index"><MathText :chemistry="chemistry" :text="line" /></li>
                <li v-if="!stepLines.length">—</li>
              </ol>
              <div v-if="editingField === 'steps'" class="edit-actions">
                <el-button link type="primary" size="small" @click="editingField = ''">完成编辑</el-button>
              </div>
            </template>
            <template v-else>
              <el-input v-model="steps" type="textarea" :rows="4" />
              <div v-if="stepLines.length" class="format-preview">
                <span class="preview-label">格式预览</span>
                <ol class="preview-steps">
                  <li v-for="(line, index) in stepLines" :key="index"><MathText :chemistry="chemistry" :text="line" /></li>
                </ol>
              </div>
            </template>
          </el-form-item>
          <el-form-item label="知识点（每行一个）"><el-input v-model="points" type="textarea" /></el-form-item>
          <el-form-item label="题目复杂度">
            <el-select v-model="complexity" clearable :empty-values="[null, undefined]" :value-on-clear="null">
              <el-option label="低 · 直接应用" :value="1" />
              <el-option label="中 · 变形" :value="2" />
              <el-option label="高 · 拓展" :value="3" />
            </el-select>
          </el-form-item>
          <el-form-item v-if="verdict !== 'correct'" label="错因">
            <div class="reason-editor">
              <el-select v-model="errorTag" clearable placeholder="标签" style="width: 130px">
                <el-option v-for="tag in reasonTags" :key="tag" :label="tag" :value="tag" />
              </el-select>
              <el-input v-model="errorReason" type="textarea" :maxlength="200 - (errorTag ? errorTag.length + 2 : 0)"
                placeholder="具体说明（可选）" />
            </div>
          </el-form-item>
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
.image-heading { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; }
.image-heading :deep(.el-select) { width: 230px; }
.image-tip { display: block; margin-top: 6px; color: var(--el-text-color-secondary); }
.format-preview { width: 100%; max-height: 180px; overflow: auto; margin-top: 8px; padding: 8px 10px;
  border: 1px dashed var(--el-border-color); border-radius: 6px; background: var(--el-fill-color-lighter); }
.format-preview .preview-label { display: block; margin-bottom: 4px; font-size: 12px; color: var(--el-text-color-secondary); }
.format-preview p { margin: 2px 0; }
.format-switch { display: flex; align-items: center; justify-content: flex-end; gap: 8px; margin-bottom: 6px;
  font-size: 13px; color: var(--el-text-color-secondary); }
.rendered-field { width: 100%; padding: 8px 10px; border: 1px solid var(--el-border-color-light);
  border-radius: 6px; background: var(--el-fill-color-blank); cursor: text; transition: border-color .15s; }
.rendered-field:hover { border-color: var(--el-color-primary); }
.edit-actions { display: flex; justify-content: flex-end; width: 100%; margin-top: 4px; }
.field-edit { margin-left: 6px; }
.preview-stem :deep(.question-text) { margin-bottom: 0; }
.rendered-options { width: 100%; margin: 0; padding: 0; list-style: none; }
.rendered-options li { padding: 2px 0; }
.preview-steps { margin: 0; padding-left: 18px; }
.manual-options { display: grid; gap: 8px; width: 100%; }
.reason-editor { display: flex; align-items: flex-start; gap: 8px; width: 100%; }
.reason-editor .el-textarea { flex: 1; }
.manual-original { min-height: 100px; margin-top: 12px; }
.manual-original :deep(.el-image) { width: 100%; max-height: 62vh; }
@media (max-width: 740px) { .manual-grade { grid-template-columns: minmax(0, 1fr); } }
</style>
