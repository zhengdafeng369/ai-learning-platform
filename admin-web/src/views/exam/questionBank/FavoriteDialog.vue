<script setup lang="ts">
import DocumentScanner from '@/components/documentScanner/DocumentScanner.vue'
import { inspectUploadImage } from '../uploadImageQuality'
import { confirmImageWarnings } from '../useUploadImageChecks'
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { prepareQuestionFigure, saveFavorite, type BankQuestion, type BankSource, type Favorite } from '@/api/questionBank'
import { questionTypes } from '../assembly/blueprint'

const emit = defineEmits<{ saved: [] }>()
const visible = ref(false)
const saving = ref(false)
const question = ref<BankQuestion>()
const source = ref<BankSource>()
const sourceLabel = ref('')
const category = ref('')
const tags = ref('')
const options = ref('')
const error = ref('')
const editId = ref<string>()
const scannedFigure = ref<File>()
const preparingFigure = ref(false)

watch(visible, show => { if (!show) scannedFigure.value = undefined })

function open(input: BankQuestion, origin: BankSource, label: string) {
  if (saving.value) return
  editId.value = undefined
  question.value = { ...input, type: questionTypes.includes(input.type) ? input.type : '解答题',
    stem: input.stem || '', answer: input.answer || '' }
  source.value = origin
  sourceLabel.value = label
  category.value = ''
  tags.value = ''
  error.value = ''
  options.value = Array.isArray(input.choices) ? input.choices.join('\n') : ''
  visible.value = true
}
function edit(row: Favorite) {
  open(row.question, { source: row.source }, row.sourceLabel)
  scannedFigure.value = undefined
  editId.value = row.id
  category.value = row.category
  tags.value = row.tags.join('，')
}

async function uploadFigure(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (file) await saveFigure(file)
}

async function saveFigure(file: File) {
  if (!question.value || preparingFigure.value) return
  const current = question.value
  scannedFigure.value = undefined
  preparingFigure.value = true
  error.value = ''
  try {
    const warnings = await inspectUploadImage(file, { maxMb: 5, formats: ['jpeg', 'png'] })
    if (!await confirmImageWarnings(warnings)) return
    current.figure = (await prepareQuestionFigure(file)).data
  }
  catch (cause) { error.value = cause instanceof Error ? cause.message : '题图上传失败' }
  finally { preparingFigure.value = false }
}
async function save() {
  if (saving.value || !question.value || !source.value) return
  error.value = ''
  saving.value = true
  try {
    const choices = question.value.type === '选择题' ? options.value.split('\n').map(option => option.trim()).filter(Boolean) : []
    await saveFavorite(source.value, { ...question.value, choices }, category.value,
      tags.value.split(/[,，]/).map(tag => tag.trim()).filter(Boolean), editId.value)
    visible.value = false
    ElMessage.success('试题已收藏')
    emit('saved')
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '收藏失败，请重试'
  } finally { saving.value = false }
}
defineExpose({ open, edit })
</script>

<template>
  <el-dialog v-model="visible" :title="editId ? '编辑收藏题' : '收藏试题'" width="min(640px, 96vw)" append-to-body :close-on-click-modal="false">
    <el-form v-if="question" label-position="top">
      <p>来源 {{ sourceLabel }}</p>
      <el-alert v-if="question.needsFigure && !question.shape && !question.figure" type="warning" :closable="false"
        title="该题依赖题图，可以先收藏。补齐可打印题图前无法分配。" />
      <el-form-item label="分类" required><el-input v-model="category" maxlength="60" placeholder="例如 三角形" /></el-form-item>
      <el-form-item label="标签"><el-input v-model="tags" placeholder="用逗号分隔，例如 易错题，期末复习" /></el-form-item>
      <el-form-item label="题型">
        <el-select v-model="question.type"><el-option v-for="type in questionTypes" :key="type" :value="type" /></el-select>
      </el-form-item>
      <el-form-item label="题干" required><el-input v-model="question.stem" type="textarea" :rows="4" maxlength="8000" /></el-form-item>
      <el-form-item v-if="question.type === '选择题'" label="选项（按 A–D 顺序，每行一个）">
        <el-input v-model="options" type="textarea" :rows="4" />
      </el-form-item>
      <el-form-item v-if="!question.shape" label="可打印题图">
        <DocumentScanner :disabled="preparingFigure" @confirm="files => scannedFigure = files[0]" />
        <el-button v-if="scannedFigure" :disabled="preparingFigure" @click="saveFigure(scannedFigure)">确认使用扫描题图</el-button>
        <input type="file" accept="image/jpeg,image/png" aria-label="上传裁剪后的题图" :disabled="preparingFigure" @change="uploadFigure" />
        <small>请只上传裁剪后的图形或表格，避免包含答案和学生信息。</small>
        <img v-if="question.figure" :src="question.figure.data" alt="题图预览" style="display: block; max-width: min(100%, 280px)" />
      </el-form-item>
      <el-form-item label="参考答案（分配前需填写）"><el-input v-model="question.answer" type="textarea" :rows="2" maxlength="4000" /></el-form-item>
      <el-alert v-if="error" type="error" :title="error" :closable="false" />
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :disabled="preparingFigure || !category.trim() || !question?.stem.trim()" :loading="saving" @click="save">保存收藏</el-button>
    </template>
  </el-dialog>
</template>
