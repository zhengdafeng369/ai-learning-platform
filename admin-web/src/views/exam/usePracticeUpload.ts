import { computed, onActivated, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  practiceUpload,
  practiceRerun,
  practiceRecords,
  practiceDelete,
  type PracticeRecord
} from '@/api/exam'
import type { PracticeSchoolStage } from '@/api/practiceSubjects'
import { practiceSubjects } from '@/api/practiceSubjects'
import { usePracticeEvents } from '@/composables/usePracticeEvents'
import { discardUploadDraft, readUploadDraft, saveUploadDraft, takePaperUpload } from './paperUploadDraft'
import { confirmImageWarnings, useUploadImageChecks } from './useUploadImageChecks'

/** 上传表单的可编辑字段：与提交时的字段顺序保持一致，草稿与恢复草稿共用同一份结构。 */
export interface UploadFormState {
  examTime: string
  title: string
  subject: string
  paperFiles: any[]
  answerFiles: any[]
}

/** 状态映射（后端：0-待处理，1-处理中，2-已完成，3-失败） */
const statusMap: Record<number, { text: string; type: string }> = {
  0: { text: '待批改', type: 'info' },
  1: { text: '批改中', type: 'warning' },
  2: { text: '已完成', type: 'success' },
  3: { text: '失败', type: 'danger' }
}

const subjectLabels: Record<string, string> = practiceSubjects

/** 试卷管理页的数据装配：列表、搜索、轮询、上传表单与草稿都集中在这里，模板只负责展示。 */
export function usePracticeUpload() {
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

  // ============ 列表数据 ============
  const loading = ref(false)
  const recordList = ref<PracticeRecord[]>([])
  const total = ref(0)
  const originalPracticeId = ref<string | null>(null)
  const pageNum = ref(1)
  const pageSize = ref(10)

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
  const uploading = ref(false)
  const uploadStatus = ref('')

  const uploadForm = reactive<UploadFormState>({
    examTime: '',
    title: '',
    subject: '',
    paperFiles: [] as any[],
    answerFiles: [] as any[]
  })

  const draftBusy = ref(false)
  const accountId = () => localStorage.getItem('userId') || ''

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

  const { checking, issues, errors: imageErrors, tooLarge, canSubmit } = useUploadImageChecks(
    () => [...uploadForm.paperFiles, ...uploadForm.answerFiles].map(file => file.raw),
  )

  // 提交上传（表单校验在弹窗内完成，校验通过后回调到这里）
  const handleUpload = async () => {
    if (uploading.value || !canSubmit.value) return
    const draftOwner = accountId()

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

  return {
    router, route, needsFeaturePurchase, canUpload, returnToRecords, subjectLabels, statusMap,
    loading, recordList, total, originalPracticeId, pageNum, pageSize,
    searchStage, uploadStage, searchForm, handleSearch, handleReset, fetchList,
    retrying, retryPractice, uploadVisible, uploading, uploadStatus, uploadForm, draftBusy, accountId,
    storeDraft, restoreDraft, clearDraft, checking, issues, imageErrors, tooLarge, canSubmit,
    handleUpload, handleViewResult, handleDelete
  }
}
