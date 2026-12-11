<script setup lang="ts">
import DocumentScanner from '@/components/documentScanner/DocumentScanner.vue'
import UploadImageFeedback from '@/views/exam/UploadImageFeedback.vue'
import { confirmImageWarnings, useUploadImageChecks } from '@/views/exam/useUploadImageChecks'
import { practiceSubjects } from '@/api/practiceSubjects'
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import QuestionText from '@/components/QuestionText.vue'
import { assignableStudents, assignFavorite, favoriteQuestions, recognizeQuestions, referenceQuestion, removeFavorite, savePhotoSelection, type BankQuestion, type Favorite } from '@/api/questionBank'
import { stagePaperUpload } from '../paperUploadDraft'
import FavoriteDialog from './FavoriteDialog.vue'

const router = useRouter()
const route = useRoute()
const permissions = usePermissionStore()
const needsFeaturePurchase = computed(() => permissions.effective.packageRequiredFeatures?.includes('RECOGNITION') ?? false)
const canWrite = computed(() => !permissions.effective.readOnlyPages.includes('/exam/question-bank'))
const dialog = ref<InstanceType<typeof FavoriteDialog>>()
const list = ref<Favorite[]>([])
const category = ref('')
const tag = ref('')
const filterSubject = ref('')
const filterType = ref('')
const categories = computed(() => [...new Set(list.value.map(row => row.category))])
const tags = computed(() => [...new Set(list.value.flatMap(row => row.tags))])
const matches = computed(() => list.value.filter(row => (!category.value || row.category === category.value)
  && (!tag.value || row.tags.includes(tag.value))
  && (!filterSubject.value || row.question.subject === filterSubject.value)
  && (!filterType.value || row.question.type === filterType.value)))
const busy = ref(false)
const error = ref('')
const students = ref<{ id: string; name: string }[]>([])
const selected = ref<Favorite>()
const assignmentOpen = ref(false)
const studentIds = ref<string[]>([])
const dueAt = ref('')
const title = ref('')

async function unfavorite(row: Favorite) {
  try { await ElMessageBox.confirm('取消个人收藏后，原试卷和已分配的练习仍可使用。', '取消收藏', { type: 'warning' }) }
  catch { return }
  await perform(async () => {
    await removeFavorite(row.id)
    list.value = list.value.filter(item => item.id !== row.id)
  })
}

async function perform(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try { await action() }
  catch (cause) { error.value = cause instanceof Error ? cause.message : '操作失败，请重试' }
  finally { busy.value = false }
}
async function refresh() {
  await perform(async () => { list.value = (await favoriteQuestions()).data })
}
onMounted(async () => {
  await refresh()
  const { practiceId, questionId } = route.query
  if (canWrite.value && typeof practiceId === 'string' && typeof questionId === 'string'
      && /^\d+$/.test(practiceId) && /^\d+$/.test(questionId)) {
    await perform(async () => {
      const { data } = await referenceQuestion(practiceId, questionId)
      dialog.value?.open(data.question, { source: 'STUDENT_PAPER', practiceId, questionId }, data.label)
    })
  }
})
const photoOpen = ref(false)
const photoSubject = ref("JHighSchool_Math")
type Photo = { id: number; file: File; url: string; ready: boolean; questions?: BankQuestion[]; error?: string }
const photos = ref<Photo[]>([])
const { checking, issues, errors: imageErrors, tooLarge, canSubmit } = useUploadImageChecks(
  () => photos.value.map(photo => photo.file), { maxMb: 5, formats: ['jpeg', 'png'] },
)
const photoError = ref('')
const recognizing = ref(false)
const savingPhotos = ref(false)
const photoCategory = ref('拍照识题')
const photoTags = ref('')
const selectedQuestions = ref<string[]>([])
const photoResults = computed(() => photos.value.flatMap((photo, page) =>
  (photo.questions ?? []).map((question, index) => ({ id: `${photo.id}-${index}`, page: page + 1, index: index + 1, question }))))
const canGrade = computed(() => !permissions.effective.hiddenPages.includes('/exam/upload')
  && !permissions.effective.readOnlyPages.includes('/exam/upload'))
let photoId = 0

function clearPhoto() {
  photos.value.forEach(photo => URL.revokeObjectURL(photo.url))
  photos.value = []
  selectedQuestions.value = []
  photoError.value = ''
}
onUnmounted(clearPhoto)

function selectPhoto(event: Event) {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files || [])
  input.value = ''
  addPhotoFiles(files)
}

function addPhotoFiles(files: File[]) {
  if (recognizing.value || !files.length) return
  photoError.value = ''
  for (const file of files) photos.value.push({ id: ++photoId, file, url: URL.createObjectURL(file), ready: false })
}

function removePhoto(photo: Photo) {
  URL.revokeObjectURL(photo.url)
  photos.value = photos.value.filter(item => item.id !== photo.id)
  selectedQuestions.value = selectedQuestions.value.filter(id => !id.startsWith(`${photo.id}-`))
}

async function recognize() {
  const pending = photos.value.filter(photo => photo.ready && !photo.questions)
  if (!pending.length || recognizing.value || !canSubmit.value) return
  recognizing.value = true
  photoError.value = ''
  try {
    if (!await confirmImageWarnings(issues.value)) return
    // Process pages sequentially to preserve order and keep each page's outcome visible.
    for (const photo of pending) {
      photo.error = undefined
      try { photo.questions = (await recognizeQuestions(photo.file, photoSubject.value)).data }
      catch (cause) { photo.error = cause instanceof Error ? cause.message : '识别失败，请重试' }
    }
  } finally { recognizing.value = false }
}

async function saveRecognized() {
  const questions = photoResults.value.filter(row => selectedQuestions.value.includes(row.id))
  if (!questions.length || !photoCategory.value.trim() || savingPhotos.value) return
  savingPhotos.value = true
  try {
    await savePhotoSelection(questions.map(row => row.question), photoCategory.value.trim(),
      photoTags.value.split(/[,，]/).map(tag => tag.trim()).filter(Boolean))
    ElMessage.success(`已收藏 ${questions.length} 道题`)
    // Remove saved results so the remaining selection can be saved without duplicating them.
    const saved = new Set(questions.map(row => row.id))
    for (const photo of photos.value) {
      if (photo.questions) photo.questions = photo.questions.filter((_, index) => !saved.has(`${photo.id}-${index}`))
    }
    selectedQuestions.value = []
    await refresh()
  } catch { /* 请求层显示错误 */ }
  finally { savingPhotos.value = false }
}

function openGrading() {
  stagePaperUpload(photoSubject.value, photos.value.map(photo => photo.file))
  photoOpen.value = false
  void router.push({ name: 'ExamUpload', query: { from: 'TeacherQuestionBank', start: '1' } })
}
async function startAssignment(row: Favorite) {
  if (busy.value) return
  selected.value = row
  title.value = `${row.category.slice(0, 55)}练习`
  dueAt.value = ''
  studentIds.value = []
  await perform(async () => {
    students.value = (await assignableStudents()).data
    assignmentOpen.value = true
  })
}
async function assign() {
  if (!selected.value || !studentIds.value.length || !dueAt.value) return
  const id = selected.value.id
  await perform(async () => {
    await assignFavorite(id, studentIds.value, title.value.trim(), dueAt.value)
    assignmentOpen.value = false
    ElMessage.success('练习已分配并通知学生')
  })
}
function canAssign(row: Favorite) {
  return Boolean(row.question.answer?.trim()) && (!row.question.needsFigure || !!row.question.shape || !!row.question.figure)
    && (row.question.type !== '选择题' || row.question.choices.length === 4)
}
</script>

<template>
  <el-card v-loading="busy">
    <template #header>
      <el-space wrap>
        <strong>我的收藏题库</strong>
        <el-button @click="router.push({ name: 'ExamAssembly' })">智能组卷</el-button>
        <el-button v-if="canWrite" type="primary" @click="photoOpen = true">拍照识题</el-button>
      </el-space>
    </template>
    <el-alert v-if="error && !assignmentOpen" type="error" :title="error" :closable="false" />
    <el-space wrap style="margin: 10px 0">
      <el-select v-model="category" clearable placeholder="全部分类" style="width: 180px">
        <el-option v-for="item in categories" :key="item" :value="item" />
      </el-select>
      <el-select v-model="tag" clearable placeholder="全部标签" style="width: 180px">
        <el-option v-for="item in tags" :key="item" :value="item" />
      </el-select>
    </el-space>
    <el-space wrap class="bank-filters">
      <el-select v-model="filterSubject" clearable placeholder="全部学科" style="width: 145px">
        <el-option v-for="(label, code) in practiceSubjects" :key="code" :label="label" :value="code" />
      </el-select>
      <el-select v-model="filterType" clearable placeholder="全部题型" style="width: 145px">
        <el-option v-for="kind in ['选择题', '填空题', '解答题']" :key="kind" :label="kind" :value="kind" />
      </el-select>
    </el-space>
    <el-empty v-if="!matches.length" description="暂无符合条件的收藏试题" />
    <el-collapse v-else>
      <el-collapse-item v-for="row in matches" :key="row.id" :name="row.id" :title="`${row.category} · ${row.sourceLabel}`">
        <el-space wrap><el-tag v-for="item in row.tags" :key="item" size="small">{{ item }}</el-tag></el-space>
        <QuestionText :content="row.question.stem" />
        <ol v-if="row.question.choices.length" type="A"><li v-for="(choice, index) in row.question.choices" :key="index"><QuestionText :content="choice" /></li></ol>
        <img v-if="row.question.figure" :src="row.question.figure.data" alt="题图" style="max-width: min(100%, 320px)" />
        <p>答案</p><QuestionText :content="row.question.answer || '待补充'" />
        <el-button v-if="canWrite" @click="dialog?.edit(row)">编辑收藏</el-button>
        <el-button v-if="canWrite" :disabled="busy" @click="unfavorite(row)">取消收藏</el-button>
        <el-button v-if="canWrite" type="primary" :disabled="busy || !canAssign(row)" @click="startAssignment(row)">分配给学生</el-button>
        <span v-if="canWrite && !canAssign(row)">编辑收藏并补齐答案、选项或题图后可分配。</span>
      </el-collapse-item>
    </el-collapse>
  </el-card>
  <el-dialog v-model="photoOpen" title="拍照识题与收藏" width="min(760px, 96vw)" destroy-on-close
    :close-on-click-modal="false" :close-on-press-escape="!recognizing && !savingPhotos" :show-close="!recognizing && !savingPhotos" @close="clearPhoto">
    <el-form-item label="试题学科">
      <el-select v-model="photoSubject" aria-label="试题学科" :disabled="recognizing || photos.some(photo => !!photo.questions)">
        <el-option v-for="(label, code) in practiceSubjects" :key="code" :value="code" :label="label" />
      </el-select>
    </el-form-item>
    <p>按试卷页序选择图片。点击「确认识别」才上传。带学生作答的试卷可直接进入正常批改。</p>
    <div class="photo-grid">
      <div v-for="(photo, index) in photos" :key="photo.id">
        <img :src="photo.url" :alt="`第 ${index + 1} 张图片预览`" class="photo-preview"
          @load="photo.ready = true" @error="photo.error = '图片无法预览，请删除后重选'" />
        <p class="photo-name">第 {{ index + 1 }} 张 · {{ photo.file.name }}</p>
        <el-alert v-if="photo.error" :title="photo.error" type="error" :closable="false" />
        <el-button link type="danger" :disabled="recognizing || savingPhotos" @click="removePhoto(photo)">删除图片</el-button>
      </div>
    </div>
    <el-alert v-if="photoError" :title="photoError" type="error" :closable="false" />
    <section v-if="photoResults.length">
      <h3>识别结果（{{ photoResults.length }} 道）</h3>
      <el-space wrap>
        <el-button :disabled="savingPhotos" @click="selectedQuestions = photoResults.map(row => row.id)">全选</el-button>
        <el-button :disabled="savingPhotos" @click="selectedQuestions = []">取消全选</el-button>
      </el-space>
      <el-checkbox-group v-model="selectedQuestions" :disabled="savingPhotos">
        <article v-for="row in photoResults" :key="row.id" class="recognized-question">
          <el-checkbox :value="row.id">第 {{ row.page }} 张 · 第 {{ row.index }} 道 · {{ row.question.type }}</el-checkbox>
          <QuestionText :content="row.question.stem" />
          <ol v-if="row.question.choices?.length" type="A"><li v-for="(choice, index) in row.question.choices" :key="index"><QuestionText :content="choice" /></li></ol>
          <p v-if="row.question.needsFigure">此题需要题图，收藏后可在「编辑收藏」中补图。</p>
          <QuestionText v-if="row.question.answer" :content="'参考答案：' + row.question.answer" />
        </article>
      </el-checkbox-group>
      <el-form label-position="top">
        <el-form-item label="收藏分类"><el-input v-model.trim="photoCategory" maxlength="60" :disabled="savingPhotos" /></el-form-item>
        <el-form-item label="标签（选填）"><el-input v-model="photoTags" placeholder="多个标签用逗号隔开" :disabled="savingPhotos" /></el-form-item>
      </el-form>
      <el-button type="success" :disabled="recognizing || !selectedQuestions.length || !photoCategory.trim()" :loading="savingPhotos"
        @click="saveRecognized">收藏所选（{{ selectedQuestions.length }}）</el-button>
    </section>
    <UploadImageFeedback :checking="checking" :issues="issues" :errors="imageErrors" :too-large="tooLarge" />
    <template #footer>
      <el-space wrap>
        <el-button tag="label" for="teacher-question-photo" :disabled="recognizing || savingPhotos">{{ photos.length ? '添加图片' : '选择图片' }}</el-button>
        <DocumentScanner :disabled="recognizing || savingPhotos" :capacity="Infinity" @scanned="addPhotoFiles([$event])" />
        <input id="teacher-question-photo" type="file" accept="image/jpeg,image/png" multiple
          class="photo-input" aria-label="选择识题图片文件" :disabled="recognizing || savingPhotos" @change="selectPhoto" />
        <el-button v-if="canGrade" :disabled="recognizing || savingPhotos || !canSubmit || !photos.length || photos.some(photo => !photo.ready)" @click="openGrading">使用这些图片批改</el-button>
        <el-tooltip :disabled="!needsFeaturePurchase" content="拍照识题需要单独购买" placement="top">
          <span :tabindex="needsFeaturePurchase ? 0 : undefined"><el-button type="primary" :disabled="needsFeaturePurchase || savingPhotos || !canSubmit || !photos.some(photo => photo.ready && !photo.questions)" :loading="recognizing"
          @click="recognize">确认识别</el-button></span>
        </el-tooltip>
      </el-space>
    </template>
  </el-dialog>
  <FavoriteDialog ref="dialog" @saved="refresh" />
  <el-dialog v-model="assignmentOpen" title="分配收藏题练习" width="min(500px, 96vw)" :close-on-click-modal="false">
    <el-form label-position="top">
      <el-form-item label="练习名称"><el-input v-model="title" maxlength="90" /></el-form-item>
      <el-form-item label="学生">
        <el-select v-model="studentIds" multiple filterable placeholder="选择本人负责的学生" no-data-text="暂无可分配学生" style="width: 100%">
          <el-option v-for="student in students" :key="student.id" :label="student.name" :value="student.id" />
        </el-select>
      </el-form-item>
      <el-form-item label="完成时间（北京时间）">
        <el-date-picker v-model="dueAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" placeholder="选择截止时间" style="width: 100%" />
      </el-form-item>
    </el-form>
    <el-alert v-if="error && assignmentOpen" type="error" :title="error" :closable="false" />
    <template #footer><el-button type="primary" :disabled="!studentIds.length || !dueAt || !title.trim()"
      :loading="busy" @click="assign">确认分配并通知</el-button></template>
  </el-dialog>
</template>

<style scoped>
.photo-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 12px; }
.recognized-question { padding: 8px 0; border-bottom: 1px solid var(--el-border-color-light); }
.photo-preview { display: block; max-width: 100%; max-height: 180px; margin: 12px auto; object-fit: contain; }
.photo-name { overflow-wrap: anywhere; }
.photo-input { position: absolute; width: 1px; height: 1px; opacity: 0; }
.photo-input:focus-visible { width: auto; height: auto; opacity: 1; }
</style>
