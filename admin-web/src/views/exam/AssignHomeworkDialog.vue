<script setup lang="ts">
/**
 * 布置作业弹层：上传原生 PDF/Word → 解析成题目 → 教师校对 → 发布到班级。
 *
 * 解析只在服务端做文本抽取，不调用批改；发布后学生才能在「班级试卷与练习」里认领。
 * 校验口径与后端一致：题干、答案非空，选择题必须四个选项，分值大于 0。
 */
import { computed, ref, watch } from 'vue'
import { ElMessage, type UploadUserFile } from 'element-plus'
import { parsePaperDocument, publishDocumentPaper, type ParsedQuestion } from '@/api/classPapers'
import { practiceSubjects } from '@/api/practiceSubjects'

const props = defineProps<{ modelValue: boolean; classId: string; className: string }>()
const emit = defineEmits<{ (event: 'update:modelValue', value: boolean): void; (event: 'published'): void }>()

const title = ref('')
const subject = ref('')
const dueAt = ref('')
const files = ref<UploadUserFile[]>([])
const sourceName = ref('')
const questions = ref<ParsedQuestion[]>([])
const parsing = ref(false)
const publishing = ref(false)
const error = ref('')

const subjectOptions = Object.entries(practiceSubjects).map(([value, label]) => ({ value, label }))
const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value),
})

/** 打开时重置，避免上一份作业的解析结果串到新班级。 */
watch(() => props.modelValue, (open) => {
  if (!open) return
  title.value = ''
  subject.value = ''
  dueAt.value = ''
  files.value = []
  sourceName.value = ''
  questions.value = []
  error.value = ''
})

function onFileChange(file: UploadUserFile) {
  files.value = [file]
  sourceName.value = file.name
  questions.value = []
  error.value = ''
}

async function parse() {
  const raw = files.value[0]?.raw
  if (!raw || parsing.value) return
  parsing.value = true
  error.value = ''
  try {
    const { data } = await parsePaperDocument(raw)
    questions.value = data.questions.map(question => ({ ...question, choices: [...question.choices] }))
    if (!title.value) title.value = sourceName.value.replace(/\.[^.]+$/, '')
    ElMessage.success(`已解析 ${data.count} 题，请核对题干、答案与分值`)
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '解析失败，请重试'
  } finally {
    parsing.value = false
  }
}

/** 选择题的四个选项用多行文本框编辑，逐行对应 A–D。 */
function choiceText(question: ParsedQuestion) {
  return question.choices.join('\n')
}
function setChoiceText(question: ParsedQuestion, text: string) {
  question.choices = text.split('\n').map(line => line.trim()).filter(Boolean).slice(0, 4)
}

const invalid = computed(() => {
  if (!title.value.trim()) return '请填写作业名称'
  if (!questions.value.length) return '请先上传试卷并解析'
  for (const [index, question] of questions.value.entries()) {
    if (!question.stem.trim()) return `第 ${index + 1} 题缺少题干`
    if (!question.answer.trim()) return `第 ${index + 1} 题缺少答案`
    if (question.score <= 0) return `第 ${index + 1} 题分值必须大于 0`
    if (question.type === '选择题' && question.choices.length !== 4) return `第 ${index + 1} 题需要四个选项`
  }
  return ''
})

async function publish() {
  if (publishing.value) return
  if (invalid.value) { error.value = invalid.value; return }
  if (!props.classId) { error.value = '请选择班级'; return }
  publishing.value = true
  error.value = ''
  try {
    await publishDocumentPaper({
      title: title.value.trim(),
      subject: subject.value || undefined,
      classId: props.classId,
      dueAt: dueAt.value || undefined,
      sourceName: sourceName.value || undefined,
      questions: questions.value.map((question, index) => ({
        no: index + 1,
        type: question.type,
        stem: question.stem.trim(),
        choices: question.type === '选择题' ? question.choices : [],
        answer: question.answer.trim(),
        score: question.score,
      })),
    })
    ElMessage.success('作业已发布，班级学生可以认领并打印')
    visible.value = false
    emit('published')
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '发布失败，请重试'
  } finally {
    publishing.value = false
  }
}
</script>

<template>
  <el-dialog v-model="visible" :title="`布置作业 · ${className}`" width="min(920px, 96vw)" :close-on-click-modal="false">
    <el-form label-width="90px" @submit.prevent="publish">
      <el-form-item label="作业名称" required>
        <el-input v-model="title" maxlength="120" show-word-limit placeholder="如：第十二周 一次函数练习" />
      </el-form-item>
      <el-form-item label="学科">
        <el-select v-model="subject" clearable placeholder="默认初中数学" style="width: 220px">
          <el-option v-for="item in subjectOptions" :key="item.value" :label="item.label" :value="item.value" />
        </el-select>
      </el-form-item>
      <el-form-item label="截止时间">
        <el-date-picker v-model="dueAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss"
          placeholder="不填表示不限制" style="width: 240px" />
      </el-form-item>
      <el-form-item label="试卷文件">
        <el-upload v-model:file-list="files" :auto-upload="false" :limit="1" accept=".pdf,.docx"
          :on-change="onFileChange" :on-remove="() => { questions = []; sourceName = '' }">
          <el-button>选择 PDF / Word</el-button>
        </el-upload>
        <el-button type="primary" plain :loading="parsing" :disabled="!files.length" @click="parse">
          {{ parsing ? '解析中…' : '解析题目' }}
        </el-button>
      </el-form-item>
    </el-form>

    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <el-alert v-else-if="questions.length" type="info" :closable="false"
      title="解析结果只是初稿：请核对题干、答案、分值与题型，确认无误后发布。" />

    <el-table v-if="questions.length" :data="questions" border max-height="420" class="parsed">
      <el-table-column label="题号" width="60" prop="no" />
      <el-table-column label="题型" width="110">
        <template #default="{ row }">
          <el-select v-model="row.type" size="small">
            <el-option label="选择题" value="选择题" />
            <el-option label="填空题" value="填空题" />
            <el-option label="解答题" value="解答题" />
          </el-select>
        </template>
      </el-table-column>
      <el-table-column label="分值" width="80">
        <template #default="{ row }"><el-input-number v-model="row.score" :min="1" :max="100" size="small" controls-position="right" /></template>
      </el-table-column>
      <el-table-column label="题干" min-width="260">
        <template #default="{ row }"><el-input v-model="row.stem" type="textarea" :rows="2" size="small" /></template>
      </el-table-column>
      <el-table-column label="选项（每行一个）" min-width="150">
        <template #default="{ row }">
          <el-input v-if="row.type === '选择题'" :model-value="choiceText(row)" type="textarea" :rows="4" size="small"
            @update:model-value="(text: string) => setChoiceText(row, text)" />
          <span v-else class="muted">—</span>
        </template>
      </el-table-column>
      <el-table-column label="答案" min-width="120">
        <template #default="{ row }"><el-input v-model="row.answer" size="small" placeholder="必填" /></template>
      </el-table-column>
    </el-table>

    <template #footer>
      <span v-if="invalid && questions.length" class="warn">{{ invalid }}</span>
      <el-button :disabled="publishing" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="publishing" :disabled="Boolean(invalid)" @click="publish">
        发布到班级
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.parsed { margin-top: 12px; }
.muted { color: var(--el-text-color-secondary); }
.warn { margin-right: auto; color: var(--el-color-warning); font-size: 12px; }
:deep(.el-dialog__footer) { display: flex; align-items: center; gap: 10px; }
</style>
