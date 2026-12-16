/**
 * 试卷（练习）管理页的组合式函数模块。
 *
 * 职责：练习记录列表的取数、搜索、分页、上传弹窗、本地草稿与后台轮询。
 * 依赖接口：@/api/exam 的 practiceUpload / practiceRerun / practiceRecords / practiceDelete；
 * 实时刷新依赖 @/composables/usePracticeEvents 的 WebSocket 事件，断线时退回 3 秒轮询。
 * 生命周期：onMounted 首次取数与启动轮询，onUnmounted 停止轮询并把 disposed 置真以丢弃在途响应；
 * onActivated 只在从教师题库跳转过来时自动打开上传弹窗。
 */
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

/**
 * 上传表单的可编辑字段：与提交时的字段顺序保持一致，草稿与恢复草稿共用同一份结构。
 */
export interface UploadFormState {
  /** 考试 / 练习时间，按后端约定的字符串格式提交，可为空。 */
  examTime: string
  /** 试卷标题，必填，提交前由表单校验保证非空。 */
  title: string
  /** 学科代码，取值来自 practiceSubjects 的键。 */
  subject: string
  /** 试卷图片（el-upload 文件项，原文件在 raw 上），至少一张。 */
  paperFiles: any[]
  /** 答案图片，可为空；有值时与试卷图一起作为多页上传。 */
  answerFiles: any[]
}

/** 状态映射（后端：0-待处理，1-处理中，2-已完成，3-失败） */
const statusMap: Record<number, { text: string; type: string }> = {
  0: { text: '待批改', type: 'info' },
  1: { text: '批改中', type: 'warning' },
  2: { text: '已完成', type: 'success' },
  3: { text: '失败', type: 'danger' }
}

/** 学科代码到中文名的映射，与 practiceSubjects 同源，供模板直接渲染。 */
const subjectLabels: Record<string, string> = practiceSubjects

/**
 * 试卷管理页的数据装配：列表、搜索、轮询、上传表单与草稿都集中在这里，模板只负责展示。
 * 副作用：挂载即取列表并启动轮询，卸载时停止轮询；订阅练习事件流用于实时刷新。
 * @returns 模板所需的列表状态、搜索条件、上传弹窗状态与操作方法（成员含义见各自声明处）。
 */
export function usePracticeUpload() {
  // ============ 路由 ============
  const router = useRouter()
  const route = useRoute()
  const permissions = usePermissionStore()
  /** 当前套餐是否还需要另外开通批改能力，为真时页面提示购买。 */
  const needsFeaturePurchase = computed(() => permissions.effective.packageRequiredFeatures?.includes('GRADING') ?? false)
  /** 是否有上传入口权限：页面既不能被隐藏也不能是只读。 */
  const canUpload = computed(() => !permissions.effective.hiddenPages.includes('/exam/upload')
    && !permissions.effective.readOnlyPages.includes('/exam/upload'))
  /**
   * 返回上传前的来源页：历史记录里前一条就是批改记录时用 router.back()，
   * 否则直接跳到 ExamRecord，避免把用户带到无关页面。
   */
  function returnToRecords() {
    const previous = router.options.history.state.back
    if (typeof previous === 'string' && router.resolve(previous).name === 'ExamRecord') router.back()
    else void router.push({ name: 'ExamRecord' })
  }

  // ============ 列表数据 ============
  /** 列表是否在首屏 / 手动刷新中（后台轮询不置真，避免闪动）。 */
  const loading = ref(false)
  /** 当前页的练习记录。 */
  const recordList = ref<PracticeRecord[]>([])
  /** 满足筛选条件的记录总数。 */
  const total = ref(0)
  /** 从原卷查看结果时记录的练习 ID，非空时结果页提供返回入口。 */
  const originalPracticeId = ref<string | null>(null)
  /** 当前页码，从 1 开始。 */
  const pageNum = ref(1)
  /** 每页条数，与分页组件联动。 */
  const pageSize = ref(10)

  // ============ 搜索 ============
  /** 搜索用的学段筛选，空字符串表示不限。 */
  const searchStage = ref<PracticeSchoolStage | ''>('')
  /** 上传表单里的学段，独立于搜索条件，不参与列表查询。 */
  const uploadStage = ref<PracticeSchoolStage | ''>('')
  /** 搜索表单的已填条件，点击搜索后才会同步到 activeFilters。 */
  const searchForm = reactive({
    title: '',
    subject: ''
  })

  /** 已生效的筛选条件（标题 / 学科 / 学段），fetchList 只读这一份。 */
  const activeFilters = ref<{ title?: string; subject?: string; schoolStage?: string }>({})
  /** 应用当前搜索条件并回到第 1 页，副作用是发起列表请求。 */
  const handleSearch = () => {
    activeFilters.value = { title: searchForm.title || undefined, subject: searchForm.subject || undefined, schoolStage: searchStage.value || undefined }
    pageNum.value = 1
    fetchList()
  }

  /** 清空搜索表单后重新检索。 */
  const handleReset = () => {
    searchForm.title = ''
    searchForm.subject = ''
    searchStage.value = ''
    handleSearch()
  }

  // ============ 获取列表 ============
  /**
   * 拉取当前页的练习记录。
   * @param background 为真表示后台刷新（轮询 / 事件触发）：不显示 loading、失败不弹提示。
   * 副作用：写 recordList / total；以自增 requestId 丢弃过期响应，组件卸载后不再回写。
   */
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
  /** 正在重新批改的记录 ID，非空时禁用其他重试按钮。 */
  const retrying = ref<string>()
  /**
   * 用原图重新批改一条记录：二次确认后调用 practiceRerun 并刷新列表。
   * 副作用：发请求并弹出成功 / 失败提示；取消确认时不报错。
   */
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

  /** 上传弹窗是否可见。 */
  const uploadVisible = ref(false)
  /** 上传请求进行中，用于禁用提交按钮。 */
  const uploading = ref(false)
  /** 上传进度文案（正在上传 N% / 正在保存），上传结束后清空。 */
  const uploadStatus = ref('')

  /** 上传表单数据，与草稿结构一一对应。 */
  const uploadForm = reactive<UploadFormState>({
    examTime: '',
    title: '',
    subject: '',
    paperFiles: [] as any[],
    answerFiles: [] as any[]
  })

  /** 草稿读写进行中，用于禁用草稿按钮。 */
  const draftBusy = ref(false)
  /** 草稿归属账号：读 localStorage 的 userId，未登录时为空串（此时不读写草稿）。 */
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

  /**
   * 保存当前表单为浏览器本地草稿（含图片原文件）。
   * 副作用：写入 IndexedDB 并提示结果；未登录（无 userId）时直接返回。
   */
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

  /**
   * 把本地草稿回填到上传表单。
   * 副作用：读取 IndexedDB；等待期间若账号切换或弹窗已关闭则放弃回填，避免数据串号。
   */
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

  /**
   * 放弃草稿：删除本地存储中的草稿并清空表单。
   * 副作用：调用 discardUploadDraft 并提示结果。
   */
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

  /** 图片质量检查的派生状态：checking 检查中、issues 提示项、imageErrors 读取失败、tooLarge 超大、canSubmit 是否可提交。 */
  const { checking, issues, errors: imageErrors, tooLarge, canSubmit } = useUploadImageChecks(
    () => [...uploadForm.paperFiles, ...uploadForm.answerFiles].map(file => file.raw),
  )

  // 提交上传（表单校验在弹窗内完成，校验通过后回调到这里）
  /**
   * 提交上传：至少一张试卷图，把试卷图与答案图按字段拼成 FormData，带进度上报地提交。
   * 副作用：发请求、刷新列表、清空表单与本地草稿；有图片质量提示时先二次确认，取消则中止上传。
   */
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

  /** 练习事件流是否已连通；连通时依赖推送刷新，不再轮询。 */
  const connected = usePracticeEvents(() => { void fetchList(!loading.value) })

  /**
   * 3 秒一次的兜底轮询：仅在事件流断开且列表里还有待处理 / 批改中的记录时才真正请求。
   * 副作用：递归 setTimeout；组件卸载（disposed）后不再续期。
   */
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
  /** 跳到结果页并带上 practiceId，由结果页自行取数与轮询。 */
  const handleViewResult = (practiceId: string) => {
    router.push({ name: 'ExamResult', query: { practiceId } })
  }

  // ============ 删除 ============
  /**
   * 删除一条练习记录：批改中（status=1）的记录直接拦截，其余二次确认后调用接口并刷新列表。
   * 副作用：发删除请求、提示结果。
   */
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
  // 首次进入拉一次列表并启动兜底轮询；卸载清理见上方的 onUnmounted。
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
