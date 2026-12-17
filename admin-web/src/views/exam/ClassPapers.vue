<script setup lang="ts">
import ExamTimeInput from '@/components/ExamTimeInput.vue'
import DocumentScanner from '@/components/documentScanner/DocumentScanner.vue'
import { uploadScan } from '@/components/documentScanner/uploadScan'
import { nextTick, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type UploadUserFile } from 'element-plus'
import { claimPaper, paperQuestions, studentPapers, type ClassPaper } from '@/api/classPapers'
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
  if (!paper.practiceId) return overdue(paper) ? '已截止' : paper.claimedAt ? '已认领待提交' : '未认领'
  if (paper.practiceStatus == null) return '已交'
  if (paper.practicePartial) return '部分可判定'
  return ['等待批改', '正在批改', '已批改', '批改失败'][Number(paper.practiceStatus)] ?? '已交'
}

/** 打印视图：认领后把题卷渲染到隐藏容器再调起浏览器打印，学生在打印对话框里可直接打印或存 PDF。 */
const printRows = ref<Omit<import('./assembly/exportWord').WordQuestion, 'answer' | 'explanation'>[]>([])
const printTitle = ref('')
const printing = ref('')
async function claimOrPrint(row: ClassPaper) {
  if (printing.value) return
  printing.value = row.id
  try {
    if (!row.claimedAt) await claimPaper(row.id)
    const { data } = await paperQuestions(row.id)
    printRows.value = data
    printTitle.value = row.title
    await refresh()
    await nextTick()
    window.print()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : '认领失败，请重试')
  } finally {
    printing.value = ''
  }
}
/** 作业提交默认按当前时间记录「考试时间」，学生只需确认即可，避免必填项挡住提交。 */
function nowLocal() {
  const now = new Date()
  const pad = (value: number) => String(value).padStart(2, '0')
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}T${pad(now.getHours())}:${pad(now.getMinutes())}:${pad(now.getSeconds())}`
}
function beginUpload(row: ClassPaper) {
  pages.value = []
  answerPages.value = []
  uploadError.value = ''
  examTime.value = nowLocal()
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
      <el-table-column label="认领" width="110">
        <template #default="{ row }">
          <el-tag v-if="row.claimedAt" type="success" size="small">已认领</el-tag>
          <el-tag v-else type="info" size="small">未认领</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="105">
        <template #default="{ row }">{{ submissionStatus(row) }}</template>
      </el-table-column>
      <el-table-column label="操作" min-width="240">
        <template #default="{ row }">
          <el-button link type="primary" :loading="downloading === row.id" @click="download(row)">下载题卷</el-button>
          <el-button v-if="!row.practiceId && !overdue(row)" link type="primary" :loading="printing === row.id"
            @click="claimOrPrint(row)">{{ row.claimedAt ? '打印题卷' : '认领并打印' }}</el-button>
          <el-button v-if="row.practiceId && [2, 3].includes(Number(row.practiceStatus))" link type="primary"
                    @click="router.push({ name: 'ExamResult', query: { practiceId: row.practiceId } })">查看批改</el-button>
          <el-button v-if="row.claimedAt && ((!row.practiceId && !overdue(row)) || Number(row.practiceStatus) === 3) && !permissions.effective.hiddenPages.includes('/exam/upload')
            && !permissions.effective.readOnlyPages.includes('/exam/upload')
            && !permissions.effective.readOnlyPages.includes('/exam/class-papers')"
            link type="primary" @click="beginUpload(row)">{{ row.practiceId ? '补传原图' : '提交作业' }}</el-button>
        </template>
      </el-table-column>
    </el-table>
  </el-card>
  <!-- 打印视图：屏幕上隐藏，认领后点「认领并打印」时输出。 -->
  <div class="paper-print" aria-hidden="true">
    <h1>{{ printTitle }}</h1>
    <p class="paper-print-tip">共 {{ printRows.length }} 题。请在题目下方或答题区作答，完成拍照后回到本页点「提交作业」。</p>
    <section v-for="(question, index) in printRows" :key="`print-${question.id}`" class="paper-print-item">
      <h2>{{ index + 1 }}.（{{ question.type }}，{{ question.score }} 分）</h2>
      <p class="paper-print-stem">{{ question.stem }}</p>
      <ol v-if="question.choices.length" class="paper-print-choices">
        <li v-for="choice in question.choices" :key="choice">{{ choice }}</li>
      </ol>
      <div class="paper-print-answer">答：</div>
    </section>
  </div>
  <el-dialog v-model="uploadOpen" :title="upload?.title" width="min(640px, 96vw)"
    :close-on-click-modal="false" :close-on-press-escape="!progress" :show-close="!progress">
    <p>请按页上传已完成的作业照片（含手写答案）。若答案写在独立答题纸上，请同时上传题卷与答题纸。</p>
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

<style>
/* 打印视图：屏幕上隐藏，打印时只输出题卷，隐藏布局外壳与页面本身。 */
.paper-print { display: none; }

@media print {
  body:has(.paper-print) .layout-aside,
  body:has(.paper-print) .layout-header { display: none !important; }
  body:has(.paper-print) .layout-container,
  body:has(.paper-print) .layout-content { height: auto !important; overflow: visible !important; padding: 0; background: #fff; }
  body:has(.paper-print) .el-card,
  body:has(.paper-print) .el-dialog__wrapper { display: none !important; }
  .paper-print {
    display: block;
    -webkit-print-color-adjust: exact;
    print-color-adjust: exact;
    color: #111827;
  }
  .paper-print h1 { margin: 0 0 6px; font-size: 20px; }
  .paper-print-tip { margin: 0 0 16px; font-size: 12px; color: #475569; }
  .paper-print-item { break-inside: avoid; page-break-inside: avoid; margin-bottom: 16px; }
  .paper-print-item h2 { margin: 0 0 6px; font-size: 13px; color: #166534; }
  .paper-print-stem { margin: 0 0 6px; font-size: 14px; line-height: 1.8; white-space: pre-wrap; }
  .paper-print-choices { margin: 0 0 10px; padding-left: 22px; font-size: 14px; line-height: 1.8; list-style: none; }
  .paper-print-answer { min-height: 64px; border-bottom: 1px dashed #9ca3af; font-size: 13px; color: #6b7280; }
}
</style>
