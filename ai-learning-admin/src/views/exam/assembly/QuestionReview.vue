<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'
import type { PaperItem } from '@/api/classPapers'

type Knowledge = { id: string; name: string; subject?: string }
type Draft = { subject: string; type: string; difficulty: number; primary: Knowledge | null; related: Knowledge[]; verified: boolean }
const emit = defineEmits<{ confirmed: [id: string] }>()
const visible = ref(false)
const loading = ref(false)
const saving = ref(false)
const searching = ref(false)
const loadFailed = ref(false)
const reviewId = ref('')
const subject = ref('JHighSchool_Math')
const known = ref<Knowledge[]>([])
const found = ref<Knowledge[]>([])
const options = computed(() => [...new Map([...known.value, ...found.value].map(item => [item.id, item])).values()])
const form = ref({ stem: '', answer: '', explanation: '', type: '', difficulty: 1, choices: ['', '', '', ''],
  primaryKnowledgeId: '', relatedKnowledgeIds: [] as string[] })
let loadSequence = 0
let searchSequence = 0
const base = '/api/practice/assembly/review'

async function open(item: PaperItem) {
  if (!item.reviewId || !item.exercise) return
  const sequence = ++loadSequence
  searchSequence++
  searching.value = false
  reviewId.value = item.reviewId
  found.value = []
  known.value = []
  loadFailed.value = false
  loading.value = true
  form.value = { stem: item.exercise.stem, answer: item.exercise.answer, explanation: item.exercise.explanation,
    type: '', difficulty: 1, choices: item.exercise.choices.length === 4 ? [...item.exercise.choices] : ['', '', '', ''],
    primaryKnowledgeId: '', relatedKnowledgeIds: [] }
  visible.value = true
  try {
    const { data } = await request.get<unknown, { data: Draft }>(base + '/' + item.reviewId)
    if (sequence !== loadSequence) return
    if (data.verified) {
      emit('confirmed', item.reviewId)
      visible.value = false
      ElMessage.info('这道题已校验入库')
      return
    }
    subject.value = data.subject
    known.value = [...(data.primary ? [data.primary] : []), ...data.related]
    Object.assign(form.value, { type: data.type, difficulty: Number(data.difficulty),
      primaryKnowledgeId: data.primary?.id ?? '', relatedKnowledgeIds: data.related.map(point => point.id) })
  } catch {
    if (sequence === loadSequence) loadFailed.value = true
  } finally {
    if (sequence === loadSequence) loading.value = false
  }
}
async function search(query: string) {
  const sequence = ++searchSequence
  searching.value = true
  try {
    const { data } = await request.get<unknown, { data: Knowledge[] }>(base + '/knowledge', { params: { query, subject: subject.value } })
    if (sequence === searchSequence) found.value = data
  } catch {
    if (sequence === searchSequence) found.value = []
  } finally {
    if (sequence === searchSequence) searching.value = false
  }
}
function retainChoices() {
  const selected = new Set([form.value.primaryKnowledgeId, ...form.value.relatedKnowledgeIds])
  known.value = options.value.filter(point => selected.has(point.id))
}
function changePrimary() {
  form.value.relatedKnowledgeIds = form.value.relatedKnowledgeIds.filter(id => id !== form.value.primaryKnowledgeId)
  retainChoices()
}
async function confirm() {
  const data = form.value
  if (saving.value || loading.value || loadFailed.value) return
  if (!data.stem.trim() || !data.answer.trim() || !data.explanation.trim() || !data.primaryKnowledgeId) {
    ElMessage.warning('请填写题干、答案、解析并选择主考点')
    return
  }
  saving.value = true
  try {
    await request.post(base + '/' + reviewId.value, { ...data, choices: data.type === '选择题' ? data.choices : [] })
    emit('confirmed', reviewId.value)
    visible.value = false
    ElMessage.success('已校验入库')
  } catch { /* 请求层显示校验结果 */ }
  finally { saving.value = false }
}
function label(point: Knowledge) {
  return point.subject ? `${point.name}（${point.subject}）` : point.name
}
defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" title="校验试题入库" width="min(94vw, 760px)" append-to-body
    :close-on-click-modal="!saving" :close-on-press-escape="!saving" :show-close="!saving">
    <el-alert v-if="loadFailed" title="校验记录加载失败，请关闭后重试" type="error" :closable="false" />
    <el-form v-else v-loading="loading" label-position="top" @submit.prevent="confirm">
      <el-form-item label="题干"><el-input v-model="form.stem" aria-label="题干" type="textarea" :rows="4" maxlength="1800" /></el-form-item>
      <el-form-item label="题型">
        <el-select v-model="form.type" aria-label="校验题型">
          <el-option v-for="type in ['选择题', '填空题', '解答题']" :key="type" :label="type" :value="type" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="form.type === '选择题'" label="选项">
        <div class="choices">
          <el-input v-for="(_, index) in form.choices" :key="index" v-model="form.choices[index]"
            :aria-label="'选项 ' + 'ABCD'[index]" maxlength="300"><template #prepend>{{ 'ABCD'[index] }}</template></el-input>
        </div>
      </el-form-item>
      <el-form-item label="答案">
        <el-input v-model="form.answer" aria-label="答案" type="textarea" :rows="2" maxlength="500"
          :placeholder="form.type === '选择题' ? '填写正确选项的内容' : undefined" />
      </el-form-item>
      <el-form-item label="解析"><el-input v-model="form.explanation" aria-label="解析" type="textarea" :rows="3" maxlength="2500" /></el-form-item>
      <el-form-item label="难度">
        <el-select v-model="form.difficulty" aria-label="校验难度">
          <el-option label="基础" :value="1" /><el-option label="进阶" :value="2" /><el-option label="拓展" :value="3" />
        </el-select>
      </el-form-item>
      <el-form-item label="主考点">
        <el-select v-model="form.primaryKnowledgeId" aria-label="校验主考点" filterable remote
          placeholder="搜索知识点" :remote-method="search" :loading="searching" @change="changePrimary">
          <el-option v-for="point in options" :key="point.id" :label="label(point)" :value="point.id" />
        </el-select>
      </el-form-item>
      <el-form-item label="关联考点">
        <el-select v-model="form.relatedKnowledgeIds" aria-label="校验关联考点" filterable remote multiple
          placeholder="搜索并选择关联考点（可选）" :multiple-limit="5" :remote-method="search" :loading="searching" @change="retainChoices">
          <el-option v-for="point in options" :key="point.id" :label="label(point)" :value="point.id"
            :disabled="point.id === form.primaryKnowledgeId" />
        </el-select>
      </el-form-item>
      <el-button native-type="submit" type="primary" :loading="saving" :disabled="loading">确认校验并入库</el-button>
    </el-form>
  </el-dialog>
</template>

<style scoped>
.choices { display: grid; gap: 8px; width: 100%; }
</style>
