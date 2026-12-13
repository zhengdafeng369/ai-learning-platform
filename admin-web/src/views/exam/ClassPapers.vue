<script setup lang="ts">
import ExamTimeInput from '@/components/ExamTimeInput.vue'
import DocumentScanner from '@/components/documentScanner/DocumentScanner.vue'
import { uploadScan } from '@/components/documentScanner/uploadScan'
import { onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type UploadUserFile } from 'element-plus'
import { paperQuestions, studentPapers, type ClassPaper } from '@/api/classPapers'
import { practiceUpload } from '@/api/exam'
import { usePermissionStore } from '@/stores/permission'
import UploadImageFeedback from './UploadImageFeedback.vue'
import { confirmImageWarnings, useUploadImageChecks } from './useUploadImageChecks'

const router = useRouter()
const permissions = usePermissionStore()
const list = ref<ClassPaper[]>([])
const loading = ref(false)
const error = ref('')
const downloading = ref('')
const upload = ref<ClassPaper>()
const pages = ref<UploadUserFile[]>([])
const answerPages = ref<UploadUserFile[]>([])
const progress = ref('')
const { checking, issues, errors: imageErrors, tooLarge, canSubmit } = useUploadImageChecks(
  () => [...pages.value, ...answerPages.value].map(file => file.raw),
)
const uploadError = ref('')
const examTime = ref('')
const uploadOpen = ref(false)
async function refresh() {
  loading.value = true
  error.value = ''
  try { list.value = (await studentPapers()).data }
  catch (cause) { error.value = cause instanceof Error ? cause.message : '加载失败，请重试' }
  finally { loading.value = false }
}
onMounted(refresh)

// 有批改中/待批改试卷时自动轮询刷新状态（每5秒）
const polling = setInterval(() => {
  if (!loading.value && list.value.some(row => row.practiceStatus === 0 || row.practiceStatus === 1)) {
    void refresh()
  }
}, 5000)
onUnmounted(() => clearInterval(polling))

function overdue(row: ClassPaper) {
  return Boolean(row.dueAt && Date.parse(row.dueAt + '+08:00') <= Date.now())
}
async function download(row: ClassPaper) {
  if (downloading.value) return
  downloading.value = row.id
  try {
    const { data } = await paperQuestions(row.id)
    const { downloadWordPaper } = await import('./assembly/exportWord')
    await downloadWordPaper(data.map(question => ({ ...question, answer: '', explanation: '' })), 'questions', row.title)
  } catch (cause) { ElMessage.error(cause instanceof Error ? cause.message : '题卷下载失败') }
  finally { downloading.value = '' }
}
function submissionStatus(paper: ClassPaper) {
  if (!paper.practiceId) return overdue(paper) ? '已截止' : '未交'
  if (paper.practiceStatus == null) return '已交'
  if (paper.practicePartial) return '部分可判定'
  return ['等待批改', '正在批改', '已批改', '批改失败'][Number(paper.practiceStatus)] ?? '已交'
}
function beginUpload(row: ClassPaper) {
  pages.value = []
  answerPages.value = []
  uploadError.value = ''
  examTime.value = ''
  upload.value = row
  uploadOpen.value = true
}
async function submit() {
  const paper = upload.value
  if (progress.value || !paper || !pages.value.length || !canSubmit.value || !examTime.value) return
  uploadError.value = ''
  progress.value = '正在准备图片…'
  try {
    if (!await confirmImageWarnings(issues.value)) return
    const form = new FormData()
    form.append('assignmentId', paper.id)
    form.append('title', paper.title)
    form.append('subject', paper.subject)
    form.append('examTime', examTime.value)
    for (const [field, files] of [['paperFiles', pages.value], ['answerFiles', answerPages.value]] as const) {
      for (const file of files) {
        if (!file.raw) throw new Error('有图片未成功读取，请重新选择')
        form.append(field, file.raw)
      }
    }
    progress.value = '正在上传…'
    const response = await practiceUpload(form, ({ loaded, total }) => {
      if (total) progress.value = loaded >= total ? '正在登记批改…' : `正在上传 ${Math.floor(100 * loaded / total)}%`
    })
    paper.practiceId = String(response.data)
    uploadOpen.value = false
    ElMessage.success('交卷成功，已进入整卷批改队列')
    await refresh()
  } catch (cause) {
    uploadError.value = cause instanceof Error ? cause.message : '交卷失败，请重试'
  } finally { progress.value = '' }
}
</script>

<template>
  <el-card v-loading="loading">
    <template #header>
      <el-space wrap>
        <strong>班级试卷与练习</strong>
        <el-button @click="router.push({ name: 'ExamRecord' })">返回批改记录</el-button>
        <el-button @click="refresh">刷新</el-button>
      </el-space>
    </template>
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <el-table :data="list" empty-text="暂无发布给你的试卷">
      <el-table-column prop="title" label="试卷名称" min-width="180" />
      <el-table-column label="类型" min-width="120">
        <template #default="{ row }">{{ row.dueAt ? '教师分配练习' : (row.className || '班级试卷') }}</template>
      </el-table-column>
      <el-table-column label="截止时间（北京时间）" min-width="168">
        <template #default="{ row }">{{ row.dueAt?.replace('T', ' ') || '—' }}</template>
      </el-table-column>
      <el-table-column label="状态" width="85">
        <template #default="{ row }">{{ submissionStatus(row) }}</template>
      </el-table-column>
      <el-table-column label="操作" min-width="190">
        <template #default="{ row }">
          <el-button link type="primary" :loading="downloading === row.id" @click="download(row)">下载题卷</el-button>
          <el-button v-if="row.practiceId && [2, 3].includes(Number(row.practiceStatus))" link type="primary"
                    @click="router.push({ name: 'ExamResult', query: { practiceId: row.practiceId } })">查看批改</el-button>
          <el-button v-if="((!row.practiceId && !overdue(row)) || Number(row.practiceStatus) === 3) && !permissions.effective.hiddenPages.includes('/exam/upload')
            && !permissions.effective.readOnlyPages.includes('/exam/upload')
            && !permissions.effective.readOnlyPages.includes('/exam/class-papers')"
            link type="primary" @click="beginUpload(row)">{{ row.practiceId ? '补传原图' : '上传纸质试卷' }}</el-button>
        </template>
      </el-table-column>
    </el-table>
  </el-card>
  <el-dialog v-model="uploadOpen" :title="upload?.title" width="min(640px, 96vw)"
    :close-on-click-modal="false" :close-on-press-escape="!progress" :show-close="!progress">
    <p>请按页上传包含题目和手写答案的完整卷面。若写在独立答题纸上，请同时上传题卷与答题纸。</p>
    <div class="class-paper-source">
      <strong>考试时间（必填）</strong>
      <ExamTimeInput v-model="examTime" :disabled="!!progress" />
    </div>
    <div class="class-paper-source">
      <strong>试卷</strong>
      <DocumentScanner :disabled="!!progress" :capacity="Infinity" @scanned="pages.push(uploadScan($event))" />
      <el-upload v-model:file-list="pages" :auto-upload="false" accept=".jpg,.jpeg,.png,.bmp" multiple
      :disabled="!!progress">
      <el-button>选择试卷照片</el-button>
      </el-upload>
    </div>
    <div class="class-paper-source">
      <strong>答题纸（可选）</strong>
      <DocumentScanner :disabled="!!progress" :capacity="Infinity" @scanned="answerPages.push(uploadScan($event))" />
      <el-upload v-model:file-list="answerPages" :auto-upload="false" accept=".jpg,.jpeg,.png,.bmp" multiple
      :disabled="!!progress">
      <el-button>选择独立答题纸（可选）</el-button>
      </el-upload>
    </div>
    <UploadImageFeedback :checking="checking" :issues="issues" :errors="imageErrors" :too-large="tooLarge" />
    <el-alert v-if="uploadError" :title="uploadError" type="error" :closable="false" />
    <template #footer>
      <el-button :disabled="!!progress" @click="uploadOpen = false">取消</el-button>
      <el-button type="primary" :loading="!!progress" :disabled="!pages.length || !canSubmit || !examTime" @click="submit">{{ progress || '提交批改' }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.class-paper-source { display: grid; gap: 8px; justify-items: start; margin-bottom: 14px; }
</style>
