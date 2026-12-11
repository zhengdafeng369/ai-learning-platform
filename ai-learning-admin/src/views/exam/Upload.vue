<template>
  <div class="upload-container">
    <h2>试卷管理</h2>
    <el-button v-if="route.query.from === 'TeacherQuestionBank'" @click="router.push({ name: 'TeacherQuestionBank' })">返回收藏题库</el-button>
    <el-button v-if="route.query.from === 'ExamRecord'" @click="returnToRecords">返回批改记录</el-button>

    <!-- 搜索栏 -->
    <el-card class="search-card" shadow="never">
      <el-form :model="searchForm" inline>
        <el-form-item label="试卷名称">
          <el-input v-model="searchForm.title" placeholder="请输入" clearable style="width:180px" />
        </el-form-item>
        <el-form-item label="学段与科目">
          <PracticeSubjectSelect v-model="searchForm.subject" v-model:stage="searchStage" filter />
          <span>仅筛选历史记录</span>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleSearch">搜索</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- 列表 -->
    <el-card>
      <div class="table-header">
        <span class="table-title">练习列表</span>
        <el-button v-if="canUpload" type="primary" @click="uploadVisible = true">
          <el-icon><Plus /></el-icon> 上传试卷
        </el-button>
      </div>

      <el-table :data="recordList" v-loading="loading" border stripe>
        <el-table-column prop="title" label="试卷名称" min-width="200" />
        <el-table-column prop="studentCode" label="学生编码" width="120" />
        <el-table-column prop="subject" label="学段与科目" width="100">
          <template #default="{ row }">{{ subjectLabels[row.subject] || row.subject }}</template>
        </el-table-column>
        <el-table-column label="状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="row.status === 2 && row.errorMsg?.startsWith('部分完成，') ? 'warning' : statusMap[row.status]?.type || 'info'" size="small">
              {{ row.status === 2 && row.errorMsg?.startsWith('部分完成，') ? '部分完成' : statusMap[row.status]?.text || '未知' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="recordList.some(row => row.status === 3 || row.errorMsg)" label="失败原因与处理" min-width="235">
          <template #default="{ row }">
            <div v-if="row.status === 3 || row.errorMsg">
              {{ row.status === 2 ? row.errorMsg : practiceFailure(row.errorMsg) }}
              <div v-if="row.status === 3"><small>查询编号 {{ row.id }}</small></div>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="上传时间" width="160" />
        <el-table-column label="操作" width="310" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" size="small" link @click="originalPracticeId = String(row.id)">查看图片</el-button>
            <el-button
                type="success"
                size="small"
                link
                :disabled="row.status !== 2"
                @click="handleViewResult(row.id)"
            >
              查看结果
            </el-button>

            <el-button v-if="row.status === 3 && row.manageable && !row.similarWritten" type="warning"
              size="small" link :loading="retrying === row.id" @click="retryPractice(row)">重新批改</el-button>
            <el-button
                type="danger"
                size="small"
                link
                :disabled="row.status === 1"
                @click="handleDelete(row)"
            >
              删除
            </el-button>


          </template>
        </el-table-column>
      </el-table>

      <AppPagination
          v-model:current-page="pageNum"
          v-model:page-size="pageSize"
          :total="total"
          :page-sizes="[10, 20, 50]"
          @current-change="fetchList()"
          @size-change="fetchList()"
      />
    </el-card>

    <!-- ========== 上传弹窗 ========== -->
    <el-dialog v-model="uploadVisible" title="上传试卷" width="min(700px, 94vw)" :close-on-click-modal="false"
      :close-on-press-escape="!uploading" :show-close="!uploading" destroy-on-close>
      <el-form
          ref="uploadFormRef"
          class="mobile-paper-form"
          :model="uploadForm"
          :rules="uploadRules"
          :disabled="uploading"
          label-width="100px"
      >
        <el-form-item label="试卷名称" prop="title">
          <el-input
              v-model="uploadForm.title"
              placeholder="如：2026年第一学期 第一次月考 数学"
              maxlength="100"
              show-word-limit
          />
        </el-form-item>

        <el-form-item label="考试时间" prop="examTime">
          <ExamTimeInput v-model="uploadForm.examTime" :disabled="uploading" />
        </el-form-item>

        <el-form-item label="学段与科目" prop="subject">
          <PracticeSubjectSelect v-model="uploadForm.subject" v-model:stage="uploadStage" />
        </el-form-item>

        <!-- ====== 试卷图片（必填） ====== -->
        <el-form-item label="试卷图片" prop="paperFiles" required>
          <DocumentScanner :disabled="uploading" :capacity="Infinity" @scanned="uploadForm.paperFiles.push(uploadScan($event))" />
          <el-upload
              v-model:file-list="uploadForm.paperFiles"
              :auto-upload="false"
              multiple
              drag
              accept=".jpg,.jpeg,.png,.bmp"
              :on-remove="() => {}"
          >
            <div style="padding: 30px 0">
              <el-icon :size="40" color="#409eff"><UploadFilled /></el-icon>
              <div style="margin-top: 12px; color: #606266;">
                拖拽或点击上传试卷图片（支持多张）
              </div>
              <div style="font-size: 12px; color: #999; margin-top: 4px;">
                支持 JPG、PNG、BMP，单张不超过 5 MB
              </div>
            </div>
          </el-upload>
          <div v-if="uploadForm.paperFiles.length" style="width: 100%">
            <div v-for="(file, index) in uploadForm.paperFiles" :key="file.uid">
              <span>第 {{ index + 1 }} 页 · {{ file.name }}</span>
              <el-button link :disabled="uploading" @click="previewPaperPage(file.raw)">预览</el-button>
              <el-button link :disabled="uploading || index === 0" @click="movePaperPage(index, -1)">上移</el-button>
              <el-button link :disabled="uploading || index === uploadForm.paperFiles.length - 1"
                @click="movePaperPage(index, 1)">下移</el-button>
            </div>
          </div>
          <div v-if="uploadForm.paperFiles.length" style="margin-top: 8px; font-size: 13px; color: #67c23a;">
            已选择 {{ uploadForm.paperFiles.length }} 张试卷图片
          </div>
        </el-form-item>

        <!-- ====== 答题卡图片（可选） ====== -->
        <el-form-item label="答题卡图片">
          <DocumentScanner :disabled="uploading" :capacity="Infinity" @scanned="uploadForm.answerFiles.push(uploadScan($event))" />
          <el-upload
              v-model:file-list="uploadForm.answerFiles"
              :auto-upload="false"
              multiple
              drag
              accept=".jpg,.jpeg,.png,.bmp"
              :on-remove="() => {}"
          >
            <div style="padding: 30px 0">
              <el-icon :size="40" color="#67c23a"><UploadFilled /></el-icon>
              <div style="margin-top: 12px; color: #606266;">
                拖拽或点击上传答题卡图片（选填，支持多张）
              </div>
              <div style="font-size: 12px; color: #999; margin-top: 4px;">
                支持 JPG、PNG、BMP，单张不超过 5 MB
              </div>
            </div>
          </el-upload>
          <div v-if="uploadForm.answerFiles.length" style="margin-top: 8px; font-size: 13px; color: #67c23a;">
            已选择 {{ uploadForm.answerFiles.length }} 张答题卡图片
          </div>
          <div style="font-size: 12px; color: #999; margin-top: 4px;">
            💡 答题卡可选，若无独立答题卡可不上传
          </div>
        </el-form-item>
        <UploadImageFeedback :checking="checking" :issues="issues" :errors="imageErrors" :too-large="tooLarge" />
      </el-form>

      <template #footer>
        <el-button v-if="accountId()" :disabled="uploading || draftBusy" @click="storeDraft">保存草稿</el-button>
        <el-button v-if="accountId()" :disabled="uploading || draftBusy" @click="restoreDraft">恢复草稿</el-button>
        <el-button v-if="accountId()" :disabled="uploading || draftBusy" @click="clearDraft">放弃草稿</el-button>
        <el-button :disabled="uploading" @click="uploadVisible = false">取消</el-button>
        <el-tooltip :disabled="!needsFeaturePurchase" content="上传批改需要单独购买" placement="top">
          <span :tabindex="needsFeaturePurchase ? 0 : undefined"><el-button type="primary" :loading="uploading" :disabled="needsFeaturePurchase || !canSubmit || draftBusy" @click="handleUpload">{{ uploadStatus || '确认上传' }}</el-button></span>
        </el-tooltip>
      </template>
    </el-dialog>
    <el-dialog v-if="paperPreview" :model-value="true" title="试卷页预览" width="min(700px, 94vw)"
      append-to-body @update:model-value="closePaperPreview">
      <img :src="paperPreview" alt="试卷页预览" style="display: block; max-width: 100%; margin: auto" />
    </el-dialog>
    <PracticeOriginalImages v-model="originalPracticeId" />
  </div>
</template>

<script setup lang="ts">
import ExamTimeInput from '@/components/ExamTimeInput.vue'
import DocumentScanner from '@/components/documentScanner/DocumentScanner.vue'
import { uploadScan } from '@/components/documentScanner/uploadScan'
import PracticeOriginalImages from './PracticeOriginalImages.vue'
import AppPagination from '@/components/AppPagination.vue'
import { practiceFailure } from './practiceFailure'
import { discardUploadDraft, readUploadDraft, saveUploadDraft, takePaperUpload } from './paperUploadDraft'
import UploadImageFeedback from './UploadImageFeedback.vue'
import { confirmImageWarnings, useUploadImageChecks } from './useUploadImageChecks'
import { computed, reactive, ref, onMounted, onActivated, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus, UploadFilled } from '@element-plus/icons-vue'
import {
  practiceUpload,
  practiceRerun,
  practiceRecords,
  practiceDelete,
  type PracticeRecord
} from '@/api/exam'
import PracticeSubjectSelect from '@/components/PracticeSubjectSelect.vue'
import type { PracticeSchoolStage } from '@/api/practiceSubjects'
import { practiceSubjects } from '@/api/practiceSubjects'
import { usePracticeEvents } from '@/composables/usePracticeEvents'

// ============ 路由 ============
const router = useRouter()
const route = useRoute()
const permissions = usePermissionStore()
const needsFeaturePurchase = computed(() => permissions.effective.packageRequiredFeatures?.includes('GRADING') ?? false)
const canUpload = computed(() => !permissions.effective.hiddenPages.includes('/exam/upload')
  && !permissions.effective.readOnlyPages.includes('/exam/upload'))
function returnToRecords() {
  const previous = router.options.history.state.back
  if (typeof previous === 'string' && router.resolve(previous).name === 'ExamRecord') router.back()
  else void router.push({ name: 'ExamRecord' })
}
const subjectLabels: Record<string, string> = practiceSubjects

// ============ 列表数据 ============
const loading = ref(false)
const recordList = ref<PracticeRecord[]>([])
const total = ref(0)
const originalPracticeId = ref<string | null>(null)
const pageNum = ref(1)
const pageSize = ref(10)

// 状态映射（后端：0-待处理，1-处理中，2-已完成，3-失败）
const statusMap: Record<number, { text: string; type: string }> = {
  0: { text: '待批改', type: 'info' },
  1: { text: '批改中', type: 'warning' },
  2: { text: '已完成', type: 'success' },
  3: { text: '失败', type: 'danger' }
}

// ============ 搜索 ============
const searchStage = ref<PracticeSchoolStage | ''>('')
const uploadStage = ref<PracticeSchoolStage | ''>('')
const searchForm = reactive({
  title: '',
  subject: ''
})

const activeFilters = ref<{ title?: string; subject?: string; schoolStage?: string }>({})
const handleSearch = () => {
  activeFilters.value = { title: searchForm.title || undefined, subject: searchForm.subject || undefined, schoolStage: searchStage.value || undefined }
  pageNum.value = 1
  fetchList()
}

const handleReset = () => {
  searchForm.title = ''
  searchForm.subject = ''
  searchStage.value = ''
  handleSearch()
}

// ============ 获取列表 ============
const fetchList = async (background = false) => {
  const requestPage = pageNum.value
  const requestSize = pageSize.value
  const requestId = ++listRequestId
  if (!background) loading.value = true
  try {
    const res = await practiceRecords(requestPage, requestSize, activeFilters.value)
    if (disposed || requestId !== listRequestId) return
    const records = res.data.records || []
    recordList.value = records.map((item: any) => ({
      id: String(item.id),   // 强制转为字符串
      title: item.title || '',
      studentCode: item.studentCode || '',
      subject: item.subject || '',
      status: Number(item.status) || 0,
      createTime: item.createTime || '',
      finishTime: item.finishTime || '',
      errorMsg: item.errorMsg,
      manageable: item.manageable,
      similarWritten: item.similarWritten
    }))
    total.value = Number(res.data.total) || 0
  } catch (error) {
    console.error('获取列表失败', error)
    if (!background) ElMessage.error('获取列表失败')
  } finally {
    if (!background && requestId === listRequestId) loading.value = false
  }
}

// ============ 上传弹窗 ============
const retrying = ref<string>()
async function retryPractice(row: PracticeRecord) {
  if (retrying.value) return
  retrying.value = row.id
  try {
    await ElMessageBox.confirm(`使用原图重新批改「${row.title}」？`, '重新批改', { type: 'warning' })
    await practiceRerun(row.id)
    ElMessage.success('已提交重新批改，可在此查看进度')
    await fetchList()
  } catch { /* 请求层显示错误 */ }
  finally { retrying.value = undefined }
}

const uploadVisible = ref(false)
onActivated(() => {
  if (route.name !== 'ExamUpload' || route.query.start !== '1' || !canUpload.value) return
  if (route.query.from === 'TeacherQuestionBank') {
    const draft = takePaperUpload()
    if (draft) {
      uploadForm.subject = draft.subject
      uploadForm.paperFiles = draft.files.map((file, index) => ({ name: file.name, uid: Date.now() + index, status: 'ready', raw: file }))
      uploadForm.answerFiles = []
      uploadForm.title = ''
      uploadForm.examTime = ''
    }
  }
  uploadVisible.value = true
})
const uploading = ref(false)
const uploadStatus = ref('')
const uploadFormRef = ref<FormInstance>()

const uploadForm = reactive({
  examTime: '',
  title: '',
  subject: '',
  paperFiles: [] as any[],
  answerFiles: [] as any[]
})

const draftBusy = ref(false)
const accountId = () => localStorage.getItem('userId') || ''
const paperPreview = ref('')

function closePaperPreview() {
  if (paperPreview.value) URL.revokeObjectURL(paperPreview.value)
  paperPreview.value = ''
}

function previewPaperPage(image: File) {
  closePaperPreview()
  paperPreview.value = URL.createObjectURL(image)
}

onUnmounted(closePaperPreview)

function movePaperPage(index: number, offset: number) {
  const [page] = uploadForm.paperFiles.splice(index, 1)
  uploadForm.paperFiles.splice(index + offset, 0, page)
}

async function storeDraft() {
  const id = accountId()
  if (!id) return
  draftBusy.value = true
  try {
    await saveUploadDraft(id, {
      title: uploadForm.title,
      examTime: uploadForm.examTime,
      subject: uploadForm.subject,
      paperFiles: uploadForm.paperFiles.map(file => file.raw).filter(Boolean),
      answerFiles: uploadForm.answerFiles.map(file => file.raw).filter(Boolean),
    })
    ElMessage.success('试卷草稿已保存在本浏览器')
  } catch {
    ElMessage.error('试卷草稿保存失败')
  } finally {
    draftBusy.value = false
  }
}

async function restoreDraft() {
  const id = accountId()
  if (!id) return
  draftBusy.value = true
  try {
    const saved = await readUploadDraft(id)
    if (id !== accountId() || !uploadVisible.value) return
    if (!saved) {
      ElMessage.info('本浏览器没有已保存的草稿')
      return
    }
    const files = (items: File[]) => items.map((file, index) => ({
      name: file.name, uid: Date.now() + index, status: 'ready', raw: file,
    }))
    uploadForm.title = saved.title
    uploadForm.examTime = saved.examTime ?? ''
    uploadForm.subject = saved.subject
    uploadForm.paperFiles = files(saved.paperFiles)
    uploadForm.answerFiles = files(saved.answerFiles)
  } catch {
    ElMessage.error('试卷草稿恢复失败')
  } finally {
    draftBusy.value = false
  }
}

async function clearDraft() {
  const id = accountId()
  if (!id) return
  draftBusy.value = true
  try {
    await discardUploadDraft(id)
    if (id !== accountId()) return
    uploadForm.title = ''
    uploadForm.examTime = ''
    uploadForm.subject = ''
    uploadStage.value = ''
    uploadForm.paperFiles = []
    uploadForm.answerFiles = []
    ElMessage.success('试卷草稿已放弃')
  } catch {
    ElMessage.error('试卷草稿清除失败')
  } finally {
    draftBusy.value = false
  }
}

const uploadRules: FormRules = {
  examTime: [{ required: true, message: '请选择考试时间', trigger: 'change' }],
  title: [{ required: true, message: '请输入试卷名称', trigger: 'blur' }],
  subject: [{ required: true, message: '请选择学科', trigger: 'change' }],
  paperFiles: [
    {
      validator: (_rule, value, callback) => {
        if (!value || value.length === 0) {
          callback(new Error('请至少上传一张试卷图片'))
        } else {
          callback()
        }
      },
      trigger: 'change'
    }
  ]
}

// 文件上传前校验

const { checking, issues, errors: imageErrors, tooLarge, canSubmit } = useUploadImageChecks(
  () => [...uploadForm.paperFiles, ...uploadForm.answerFiles].map(file => file.raw),
)

// 提交上传
const handleUpload = async () => {
  if (!uploadFormRef.value || uploading.value || !canSubmit.value) return
  const draftOwner = accountId()
  await uploadFormRef.value.validate(async (valid) => {
    if (!valid || uploading.value || !canSubmit.value) return

    if (uploadForm.paperFiles.length === 0) {
      ElMessage.warning('请至少上传一张试卷图片')
      return
    }

    uploading.value = true
    try {
      const formData = new FormData()
      formData.append('title', uploadForm.title)
      formData.append('subject', uploadForm.subject)
      formData.append('examTime', uploadForm.examTime)

      const pages = [
        ...uploadForm.paperFiles.map(file => ({ field: 'paperFiles', image: file.raw })),
        ...uploadForm.answerFiles.map(file => ({ field: 'answerFiles', image: file.raw }))
      ]
      if (!await confirmImageWarnings(issues.value)) return
      for (const page of pages) {
        if (!page.image) throw new Error('有图片未成功读取，请重新选择')
        formData.append(page.field, page.image)
      }
      if (!uploadVisible.value) return

      uploadStatus.value = '正在上传'
      const res = await practiceUpload(formData, ({ loaded, total }) => {
        if (!total) return
        uploadStatus.value = loaded >= total ? '正在保存' : `正在上传 ${Math.floor(loaded / total * 100)}%`
      })
      const practiceId = String(res.data?.id ?? res.data)
      ElMessage.success(`上传成功！练习ID: ${practiceId}`)

      uploadVisible.value = false
      // 重置表单
      uploadForm.title = ''
      uploadForm.examTime = ''
      uploadForm.subject = ''
      uploadStage.value = ''
      uploadForm.paperFiles = []
      uploadForm.answerFiles = []
      if (draftOwner) void discardUploadDraft(draftOwner).catch(() => ElMessage.warning('试卷已上传，本地草稿清除失败'))

      searchForm.title = ''
      searchForm.subject = ''
      searchStage.value = ''
      activeFilters.value = {}
      pageNum.value = 1
      await fetchList()
    } catch (error: any) {
      ElMessage.error(error?.message || '上传失败')
    } finally {
      uploading.value = false
      uploadStatus.value = ''
    }
  })
}

let listRequestId = 0
let disposed = false
let pollingTimer: ReturnType<typeof setTimeout> | undefined

const connected = usePracticeEvents(() => { void fetchList(!loading.value) })

function schedulePolling() {
  pollingTimer = setTimeout(async () => {
    if (!connected.value && !loading.value && recordList.value.some(row => row.status === 0 || row.status === 1)) {
      await fetchList(true)
    }
    if (!disposed) schedulePolling()
  }, 3000)
}

onUnmounted(() => {
  disposed = true
  clearTimeout(pollingTimer)
})

// ============ 查看结果 ============
const handleViewResult = (practiceId: string) => {
  router.push({ name: 'ExamResult', query: { practiceId } })
}

// ============ 删除 ============
const handleDelete = async (row: PracticeRecord) => {
  if (row.status === 1) {
    ElMessage.warning('批改中的记录不能删除')
    return
  }
  try {
    await ElMessageBox.confirm(`确定删除「${row.title}」吗？`, '确认删除', {
      type: 'warning',
      confirmButtonText: '确定删除',
      cancelButtonText: '取消'
    })
    await practiceDelete(row.id)
    ElMessage.success('删除成功')
    await fetchList()
  } catch {
    // 取消操作
  }
}

// ============ 初始化加载 ============
onMounted(() => {
  fetchList()
  schedulePolling()
})
</script>

<style scoped lang="scss" src="./Upload.scss"></style>
