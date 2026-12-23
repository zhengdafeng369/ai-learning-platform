<script setup lang="ts">
import DocumentScanner from '@/components/documentScanner/DocumentScanner.vue'
import UploadImageFeedback from '@/views/exam/UploadImageFeedback.vue'
import { confirmImageWarnings, useUploadImageChecks } from '@/views/exam/useUploadImageChecks'
import { defineAsyncComponent, nextTick, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import MathText from '@/components/MathText.vue'
import QuestionText from '@/components/QuestionText.vue'
import { generateSimilarExercise, gradeSimilarPhotos, submitSimilarExercise } from '@/api/similarExercise'
import type { SimilarPrompt, SimilarResult } from '@/api/similarExercise'

const SimilarGeometry = defineAsyncComponent(() => import('@/components/SimilarGeometry.vue'))
const props = defineProps<{ practiceId: string; questionId: string; disabled?: boolean }>()
const router = useRouter()
const photos = ref<File[]>([])
const { checking, issues, errors: imageErrors, tooLarge, canSubmit } = useUploadImageChecks(
  () => photos.value, { maxMb: 5, formats: ['jpeg', 'png'] },
)
const photoInput = ref<HTMLInputElement>()
const recordId = ref('')
const visible = ref(false)
const opened = ref(false)
const loading = ref(false)
const submitting = ref(false)
const exercise = ref<SimilarPrompt>()
const result = ref<SimilarResult>()
const answer = ref('')
const answerInput = ref<{ input?: HTMLInputElement }>()
const symbols = [
  { text: '√', label: '插入根号', value: '√' },
  { text: '−', label: '插入负号', value: '−' },
  { text: '/', label: '插入分数线', value: '/' },
  { text: '( )', label: '插入括号', value: '()' },
  { text: ',', label: '插入坐标逗号', value: ',' },
  { text: 'π', label: '插入圆周率', value: 'π' },
  { text: '+', label: '插入加号', value: '+' },
  { text: '×', label: '插入乘号', value: '×' },
  { text: '÷', label: '插入除号', value: '÷' },
  { text: '±', label: '插入正负号', value: '±' },
  { text: '²', label: '插入平方', value: '²' },
  { text: '³', label: '插入立方', value: '³' },
  { text: '=', label: '插入等号', value: '=' },
  { text: '≠', label: '插入不等号', value: '≠' },
  { text: '≤', label: '插入小于等于', value: '≤' },
  { text: '≥', label: '插入大于等于', value: '≥' },
  { text: '%', label: '插入百分号', value: '%' },
  { text: '°', label: '插入度数', value: '°' },
  { text: '∠', label: '插入角符号', value: '∠' },
  { text: '⊥', label: '插入垂直符号', value: '⊥' },
  { text: '∥', label: '插入平行符号', value: '∥' },
  { text: '△', label: '插入三角形符号', value: '△' },
  { text: '<', label: '插入小于号', value: '<' },
  { text: '>', label: '插入大于号', value: '>' },
  { text: '^', label: '插入乘方符号', value: '^' },
  { text: '≈', label: '插入约等号', value: '≈' },
  { text: '∞', label: '插入无穷符号', value: '∞' },
  { text: '∪', label: '插入并集符号', value: '∪' },
  { text: '∩', label: '插入交集符号', value: '∩' },
  { text: '∈', label: '插入属于符号', value: '∈' },
  { text: '∽', label: '插入相似符号', value: '∽' },
  { text: '≅', label: '插入全等符号', value: '≅' }
]

function mathValue(value: string) {
  const fraction = /^(-?\d+)\/(\d+)$/.exec(value)
  if (fraction) return `$\\frac{${fraction[1]}}{${fraction[2]}}$`
  return `$${value}$`
}

async function insertSymbol(value: string) {
  const input = answerInput.value?.input
  const start = input?.selectionStart ?? answer.value.length
  const end = input?.selectionEnd ?? start
  const selected = answer.value.slice(start, end)
  const inserted = value === '()' ? `(${selected})` : value + selected
  if (answer.value.length - selected.length + inserted.length > 80) return
  answer.value = answer.value.slice(0, start) + inserted + answer.value.slice(end)
  const caret = start + inserted.length - (value === '()' && !selected ? 1 : 0)
  await nextTick()
  input?.focus()
  input?.setSelectionRange(caret, caret)
}

async function generate() {
  if (loading.value || submitting.value) return
  visible.value = true
  if (exercise.value && !result.value && !recordId.value) return
  loading.value = true
  exercise.value = undefined
  result.value = undefined
  answer.value = ''
  photos.value = []
  recordId.value = ''
  try {
    exercise.value = await generateSimilarExercise(props.practiceId, props.questionId)
  } catch {
    // Global request handling shows the server error.
  } finally {
    loading.value = false
  }
}

async function submit() {
  const current = exercise.value
  if (!current || submitting.value || result.value || !answer.value.trim()) return
  submitting.value = true
  try {
    result.value = await submitSimilarExercise(current.id, answer.value.trim())
    answer.value = result.value.submitted
  } catch {
    // Keep the current question and answer available for correction or retry.
  } finally {
    submitting.value = false
  }
}

function addPhotos(event: Event) {
  const input = event.target as HTMLInputElement
  const selected = Array.from(input.files ?? [])
  input.value = ''
  if (photos.value.length + selected.length > 3) {
    ElMessage.warning('最多上传 3 张照片')
    return
  }
  photos.value.push(...selected)
}

async function submitPhotos() {
  if (!exercise.value || !photos.value.length || submitting.value || recordId.value || !canSubmit.value) return
  submitting.value = true
  try {
    if (!await confirmImageWarnings(issues.value)) return
    const receipt = await gradeSimilarPhotos(exercise.value.id, photos.value)
    recordId.value = receipt.practiceId
    photos.value = []
  } catch {
    // Retain the selected images to allow a retry.
  } finally {
    submitting.value = false
  }
}

function openRecord() {
  visible.value = false
  void router.push({ name: 'ExamResult', query: { practiceId: recordId.value } })
}

function open() {
  visible.value = true
  if (!exercise.value) void generate()
}
</script>

<template>
  <el-tooltip v-if="disabled" content="生成同类题需要单独购买，请查看学生套餐" placement="top">
    <span tabindex="0" @click.stop><el-button type="primary" plain size="small" disabled>生成同类题</el-button></span>
  </el-tooltip>
  <el-button v-else type="primary" plain size="small" @click.stop="open">生成同类题</el-button>
  <el-dialog v-model="visible" title="同类题练习" width="min(600px, 94vw)"
    append-to-body @opened="opened = true" @close="opened = false">
    <p v-if="loading" role="status">正在生成并校验题目…</p>
    <template v-else-if="exercise">
      <p v-if="exercise.sourceTitle" class="similar-source">仿照《{{ exercise.sourceTitle }}》第 {{ exercise.sourceQuestionNo }} 题</p>
      <QuestionText :content="exercise.stem" />
      <SimilarGeometry v-if="opened && exercise.shape" :key="exercise.id" :shape="exercise.shape" />
      <section v-if="exercise.written" class="similar-answer">
        <template v-if="recordId">
          <p role="status">已完成 AI 批改，结果已保存到批改记录。</p>
          <el-button type="primary" @click="openRecord">查看批改记录</el-button>
          <el-button @click="generate">再生成一题</el-button>
        </template>
        <template v-else>
          <p>在纸上写出完整解题过程，拍照上传。最多 3 张 JPG 或 PNG，每张不超过 5 MB。</p>
          <el-button :disabled="submitting || photos.length >= 3" @click="photoInput?.click()">上传答案照片</el-button>
          <DocumentScanner :disabled="submitting || photos.length >= 3" :capacity="3 - photos.length"
            @confirm="files => photos.push(...files)" />
          <input ref="photoInput" type="file" accept="image/jpeg,image/png" multiple hidden
            :disabled="submitting" @change="addPhotos" />
          <ul v-if="photos.length">
            <li v-for="(photo, index) in photos" :key="index">
              {{ photo.name }}
              <el-button link type="danger" :disabled="submitting" @click="photos.splice(index, 1)">移除</el-button>
            </li>
          </ul>
    <UploadImageFeedback :checking="checking" :issues="issues" :errors="imageErrors" :too-large="tooLarge" />
          <el-button type="primary" :loading="submitting" :disabled="!photos.length || !canSubmit" @click="submitPhotos">
            {{ submitting ? '正在批改' : '提交照片并批改' }}
          </el-button>
        </template>
      </section>
      <el-form v-else class="similar-answer" label-position="top" @submit.prevent="submit">
        <el-form-item v-if="exercise.options?.length" label="请选择一个答案">
          <el-radio-group v-model="answer" class="similar-options" :disabled="submitting || Boolean(result)">
            <el-radio v-for="option in exercise.options" :key="option.key" :value="option.key" border>
              <strong>{{ option.key }}.</strong> <MathText :text="mathValue(option.text)" />
            </el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-else label="你的答案">
          <el-input ref="answerInput" v-model="answer" :placeholder="exercise.hint" :maxlength="80"
            :disabled="submitting || Boolean(result)" />
          <div v-if="!result" class="similar-symbols">
            <el-button v-for="symbol in symbols" :key="symbol.value" size="small" native-type="button"
              :aria-label="symbol.label" :disabled="submitting"
              @mousedown.prevent @click="insertSymbol(symbol.value)">{{ symbol.text }}</el-button>
          </div>
          <small v-if="!result" class="similar-hint">根号 3 可点 √ 后输入 3，也可以输入 sqrt(3)。请按题目要求填写结果。</small>
        </el-form-item>
        <el-button v-if="!result" type="primary" native-type="submit" :loading="submitting"
          :disabled="!answer.trim()">提交答案</el-button>
      </el-form>
      <section v-if="result" aria-live="polite">
        <el-tag :type="result.correct ? 'success' : 'warning'">{{ result.correct ? '回答正确' : '答案有误' }}</el-tag>
        <p><strong>参考答案：</strong><span v-if="result.correctOption">{{ result.correctOption }}. </span><MathText :text="mathValue(result.answer)" /></p>
        <p><strong>解析：</strong><MathText :text="result.explanation" /></p>
        <template v-if="result.steps.length">
          <strong>作图步骤</strong>
          <ol><li v-for="step in result.steps" :key="step">{{ step }}</li></ol>
        </template>
        <el-button @click="generate">再生成一题</el-button>
      </section>
    </template>
    <div v-else>
      <p>暂未生成题目。</p>
      <el-button @click="generate">重新生成</el-button>
    </div>
  </el-dialog>
</template>

<style scoped>
.similar-source { color: var(--el-text-color-secondary); overflow-wrap: anywhere; }
.similar-answer { margin-block: 16px; }
.similar-options { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); width: 100%; gap: 8px; }
.similar-options :deep(.el-radio) { margin: 0; height: auto; min-height: 42px; white-space: normal; }
.similar-symbols { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 8px; }
.similar-symbols :deep(.el-button) { margin: 0; min-width: 36px; }
.similar-hint { width: 100%; line-height: 1.4; margin-top: 6px; color: var(--el-text-color-secondary); }
@media (max-width: 480px) {
  .similar-options { grid-template-columns: 1fr; }
}
</style>
