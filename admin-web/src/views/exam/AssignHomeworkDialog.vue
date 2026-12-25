<script setup lang="ts">
/**
 * 布置作业弹层：上传原生 PDF/Word → 解析成「大题 + 材料 + 小问」→ 教师校对 → 发布到班级。
 *
 * 解析只在服务端做文本抽取（图片型 PDF 走本地 OCR），不调用批改；发布后学生才能在「班级试卷与练习」里认领。
 * 校验口径与后端一致：题干非空、分值大于 0、选择题 2–7 个选项；答案可留空（学生版试卷通常不含答案）。
 */
import { computed, ref, watch } from 'vue'
import { ElMessage, type UploadUserFile } from 'element-plus'
import { parsePaperDocument, publishDocumentPaper, type ParsedGroup, type ParsedQuestion } from '@/api/classPapers'
import {
  practiceSubjects, practiceSchoolStages, practiceSubjectsForStage, type PracticeSchoolStage
} from '@/api/practiceSubjects'
import { stageOfGrade } from '@/utils/registration'

const props = defineProps<{ modelValue: boolean; classId: string; className: string; grade?: string }>()
const emit = defineEmits<{ (event: 'update:modelValue', value: boolean): void; (event: 'published'): void }>()

const title = ref('')
const subject = ref('')
const dueAt = ref('')
const files = ref<UploadUserFile[]>([])
const sourceName = ref('')
const stored = ref('')
const groups = ref<ParsedGroup[]>([])
const questions = computed(() => groups.value.flatMap(group => group.questions))
const parsing = ref(false)
const publishing = ref(false)
const error = ref('')

/** 班级年级决定学段：小学班只列小学科目，避免选到高中化学这类跨学段学科。 */
const stageName = computed(() => stageOfGrade(props.grade))
const stageCode = computed<PracticeSchoolStage | ''>(() => (Object.keys(practiceSchoolStages) as PracticeSchoolStage[])
  .find(code => practiceSchoolStages[code] === stageName.value) ?? '')
const subjectOptions = computed(() => stageCode.value
  ? practiceSubjectsForStage(stageCode.value).map(([value, label]) => ({ value, label }))
  : Object.entries(practiceSubjects).map(([value, label]) => ({ value, label })))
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
  groups.value = []
  stored.value = ''
  error.value = ''
})

/** 截止时间不能选到过去的日期，避免发布即过期。 */
function pastDate(date: Date) {
  const today = new Date()
  today.setHours(0, 0, 0, 0)
  return date.getTime() < today.getTime()
}

/** 与后端 parse-document 的上限保持一致，超限直接拦在浏览器，避免白传一次。 */
const MAX_DOCUMENT_BYTES = 20 * 1024 * 1024

function onFileChange(file: UploadUserFile) {
  if ((file.size ?? 0) > MAX_DOCUMENT_BYTES) {
    files.value = []
    sourceName.value = ''
    groups.value = []
  stored.value = ''
    error.value = 'PDF / Word 文件不能超过 20 MB，请压缩或拆分后重新上传'
    return
  }
  files.value = [file]
  sourceName.value = file.name
  groups.value = []
  stored.value = ''
  error.value = ''
  // 选完文件直接解析，少一步操作；失败时还能点「解析题目」重试。
  void parse(file)
}

async function parse(file?: UploadUserFile) {
  const raw = (file ?? files.value[0])?.raw
  if (!raw || parsing.value) return
  parsing.value = true
  error.value = ''
  try {
    const { data } = await parsePaperDocument(raw)
    stored.value = data.stored
    groups.value = data.groups.map(group => ({
      title: group.title ?? '',
      material: group.material ?? '',
      quality: group.quality,
      questions: (group.questions ?? []).map(question => ({ ...question, choices: [...(question.choices ?? [])] })),
    }))
    if (!title.value) title.value = sourceName.value.replace(/\.[^.]+$/, '')
    const quality = data.groups[0]?.quality
    if (quality && !quality.ok) {
      ElMessage.warning(`已解析 ${questions.value.length} 题（声明 ${quality.declared_total} 题），请重点核对缺失题号：${quality.issues.slice(0, 2).join('；')}`)
    } else {
      ElMessage.success(`已解析 ${questions.value.length} 题、${groups.value.length} 个大题，请核对材料与题干`)
    }
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '解析失败，请重试'
  } finally {
    parsing.value = false
  }
}

/** 选择题选项用多行文本框编辑，逐行对应 A–G。 */
function choiceText(question: ParsedQuestion) {
  return question.choices.join('\n')
}
function setChoiceText(question: ParsedQuestion, text: string) {
  question.choices = text.split('\n').map(line => line.trim()).filter(Boolean).slice(0, 7)
}

const invalid = computed(() => {
  if (!title.value.trim()) return '请填写作业名称'
  if (!subject.value) return `请选择${stageName.value || ''}学科`
  if (dueAt.value && new Date(dueAt.value).getTime() <= Date.now()) return '截止时间必须晚于当前时间'
  if (!questions.value.length) return '请先上传试卷并解析题目'
  for (const [index, question] of questions.value.entries()) {
    if (!question.stem.trim()) return `第 ${index + 1} 题缺少题干`
    if (question.score <= 0) return `第 ${index + 1} 题分值必须大于 0`
    if (question.type === '选择题' && (question.choices.length < 2 || question.choices.length > 7)) return `第 ${index + 1} 题需要 2–7 个选项`
  }
  return ''
})
/** 学生版试卷通常不含答案：留空不阻断发布，但需要提醒教师这些题只能人工判分。 */
const missingAnswers = computed(() => questions.value.filter(question => !question.answer.trim()).length)

async function publish() {
  if (publishing.value) return
  if (invalid.value) { error.value = invalid.value; return }
  if (!props.classId) { error.value = '请选择班级'; return }
  publishing.value = true
  error.value = ''
  try {
    await publishDocumentPaper({
      title: title.value.trim(),
      subject: subject.value,
      classId: props.classId,
      dueAt: dueAt.value || undefined,
      sourceName: sourceName.value || undefined,
      stored: stored.value || undefined,
      groups: groups.value
        .map(group => ({
          title: group.title.trim(),
          material: group.material.trim(),
          questions: group.questions.map(question => ({
            // 保留试卷印刷题号，批改时发布卷的题号/题型匹配才能对到 OCR 题号。
            no: question.no,
            questionKey: question.questionKey,
            type: question.type,
            stem: question.stem.trim(),
            choices: question.type === '选择题' ? question.choices : [],
            answer: question.answer.trim(),
            score: question.score,
          })),
        }))
        .filter(group => group.questions.length),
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
      <el-form-item label="学科" required>
        <el-select v-model="subject" clearable :placeholder="`请选择${stageName || ''}学科`" style="width: 220px">
          <el-option v-for="item in subjectOptions" :key="item.value" :label="item.label" :value="item.value" />
        </el-select>
        <span class="hint">按班级年级{{ grade ? `「${grade}」` : '' }}筛选{{ stageName ? `，仅列${stageName}科目` : '' }}</span>
      </el-form-item>
      <el-form-item label="截止时间">
        <el-date-picker v-model="dueAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss"
          :disabled-date="pastDate" placeholder="不填表示不限制" style="width: 240px" />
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
    <el-alert v-else-if="parsing" type="warning" :closable="false"
      title="正在解析：文字型 PDF/Word 几秒完成；图片型 PDF 会逐页本地 OCR，10 页约需 5 分钟，请勿关闭窗口。" />
    <el-alert v-else-if="questions.length" :type="missingAnswers ? 'warning' : 'info'" :closable="false"
      :title="missingAnswers
        ? `解析结果只是初稿：有 ${missingAnswers} 题未填答案。学生版试卷一般不含答案，可以留空发布，但这些题只能人工判分；题干、分值与题型仍需核对。`
        : '解析结果只是初稿：请核对题干、答案、分值与题型，确认无误后发布。'" />

    <div v-if="groups.length" class="groups">
      <section v-for="(group, groupIndex) in groups" :key="groupIndex" class="group">
        <header class="group-head">
          <strong>{{ group.title || '未分组' }}</strong>
          <span class="muted">{{ group.questions.length }} 道小问</span>
          <el-button link type="danger" size="small" @click="groups.splice(groupIndex, 1)">删除大题</el-button>
        </header>
        <el-input v-if="group.material || group.title.includes('阅读')" v-model="group.material"
          type="textarea" :autosize="{ minRows: 2, maxRows: 6 }" size="small" class="material"
          placeholder="大题材料（阅读短文、完形/语法填空正文），学生打印时会显示在小问前面" />
        <el-table :data="group.questions" border class="parsed">
          <el-table-column label="题号" width="60" prop="no" />
          <el-table-column label="题型" width="110">
            <template #default="{ row }">
              <el-select v-model="row.type" size="small">
                <el-option label="选择题" value="选择题" />
                <el-option label="填空题" value="填空题" />
                <el-option label="判断题" value="判断题" />
                <el-option label="计算题" value="计算题" />
                <el-option label="解答题" value="解答题" />
                <el-option label="作文题" value="作文题" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column label="分值" width="80">
            <template #default="{ row }"><el-input-number v-model="row.score" :min="1" :max="100" size="small" controls-position="right" /></template>
          </el-table-column>
          <el-table-column label="题干" min-width="240">
            <template #default="{ row }"><el-input v-model="row.stem" type="textarea" :rows="2" size="small" /></template>
          </el-table-column>
          <el-table-column label="选项（每行一个）" min-width="150">
            <template #default="{ row }">
              <el-input v-if="row.type === '选择题'" :model-value="choiceText(row)" type="textarea" :rows="4" size="small"
                @update:model-value="(text: string) => setChoiceText(row, text)" />
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column label="答案" min-width="110">
            <template #default="{ row }"><el-input v-model="row.answer" size="small" placeholder="可留空" /></template>
          </el-table-column>
          <el-table-column label="操作" width="70" align="center">
            <template #default="{ $index }">
              <el-button link type="danger" size="small" @click="group.questions.splice($index, 1)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </section>
    </div>

    <template #footer>
      <span v-if="invalid" class="warn">{{ invalid }}</span>
      <el-button :disabled="publishing" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="publishing" :disabled="Boolean(invalid)" @click="publish">
        发布到班级
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.groups { margin-top: 12px; max-height: 460px; overflow: auto; }
.group { margin-bottom: 16px; }
.group-head { display: flex; align-items: center; gap: 10px; margin-bottom: 6px; }
.material { margin-bottom: 8px; }
.parsed { margin-top: 4px; }
.muted { color: var(--el-text-color-secondary); }
.hint { margin-left: 10px; color: var(--el-text-color-secondary); font-size: 12px; }
.warn { margin-right: auto; color: var(--el-color-warning); font-size: 12px; }
:deep(.el-dialog__footer) { display: flex; align-items: center; gap: 10px; }
</style>
