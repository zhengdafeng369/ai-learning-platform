<script setup lang="ts">
import PracticeOriginalImages from './PracticeOriginalImages.vue'
import PracticeDisciplineTabs from '@/components/PracticeDisciplineTabs.vue'
import AppPagination from '@/components/AppPagination.vue'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import { ROLE, usePermissionStore } from '@/stores/permission'
import { useUserStore } from '@/stores/modules/user'
const user = useUserStore()
import { computed, reactive, ref, onActivated, onDeactivated, onUnmounted, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import { practiceRecords, practiceDelete, practiceRerun, practiceManagedStudents } from '@/api/exam'
import { cancelPractice } from '@/api/practice'
import type { ManagedStudent, PracticeFilters, PracticeRecord } from '@/api/exam'
import { practiceFailure } from './practiceFailure'
import { practiceSubjects } from '@/api/practiceSubjects'
import { usePracticeEvents } from '@/composables/usePracticeEvents'

// 批改记录列表字段
type RecordItem = PracticeRecord & {
  studentName?: string
  examName?: string
}

const router = useRouter()
const permissions = usePermissionStore()
const isStudent = computed(() => (user.userInfo?.role || user.userInfo?.userType) === 'STUDENT')
const isTeacher = computed(() => (user.userInfo?.role || user.userInfo?.userType) === 'TEACHER')
const useWorkspace = computed(() => isStudent.value || isTeacher.value)
const canUpload = computed(() => !permissions.effective.hiddenPages.includes('/exam/upload')
  && !permissions.effective.readOnlyPages.includes('/exam/upload'))
const title = computed(() => permissions.menuList.flatMap(item => item.children ?? [item])
  .find(item => item.path === '/exam/record')?.meta.title ?? '批改记录')
let active = false
const route = useRoute()
const recordId = computed(() => typeof route.query.recordId === 'string' && /^[1-9][0-9]{0,18}$/.test(route.query.recordId)
  ? route.query.recordId : undefined)
const fromStudentList = computed(() => route.query.from === 'student-list')
const subjectLabels: Record<string, string> = practiceSubjects
const loading = ref(false)
const recordList = ref<RecordItem[]>([])
const total = ref(0)
const originalPracticeId = ref<string | null>(null)
const pageNum = ref(1)
const pageSize = ref(10)

const students = ref<ManagedStudent[]>([])
const studentId = ref('')
const searchForm = reactive({
  title: '',
  dateRange: null as [string, string] | null
})
const filters = ref<PracticeFilters>({})
const discipline = ref('')
let listRequest = 0

// ---------- 获取列表 ----------
const fetchList = async () => {
  const request = ++listRequest
  loading.value = true
  try {
    const res = await practiceRecords(pageNum.value, pageSize.value, { ...filters.value, discipline: discipline.value || undefined, recordId: recordId.value, studentId: studentId.value || undefined })
    if (request !== listRequest) return
    const data = res.data?.data || res.data || {}
    recordList.value = (data.records || []).map((row: RecordItem) => ({
      ...row, id: String(row.id), status: Number(row.status)
    }))
    total.value = Number(data.total) || 0

  } catch (error) {
    console.error('获取列表失败', error)
    ElMessage.error('加载失败')
  } finally {
    if (request === listRequest) loading.value = false
  }
}

const handleSearch = () => {
  filters.value = { title: searchForm.title.trim() || undefined,
    from: searchForm.dateRange?.[0], to: searchForm.dateRange?.[1] }
  pageNum.value = 1
  fetchList()
}
const handleReset = () => {
  Object.assign(searchForm, { title: '', dateRange: null })
  handleSearch()
}

// ---------- 查看详情 ----------
const handleDetail = (row: RecordItem, edit = false) => {
  router.push({ name: 'ExamResult', query: { practiceId: row.id, studentId: studentId.value || undefined,
    from: fromStudentList.value ? 'student-list' : undefined, edit: edit ? '1' : undefined } })
}

// ---------- 删除 ----------
const handleDelete = (row: RecordItem) => {
  const tip = row.status === 1
    ? `该任务正在批改中，删除前会先停止批改。确定删除「${row.title || row.examName}」的批改记录？`
    : `确定删除「${row.title || row.examName}」的批改记录？`
  ElMessageBox.confirm(tip, '确认删除', { type: 'warning' })
      .then(async () => {
        await practiceDelete(row.id)
        ElMessage.success('删除成功')
        fetchList()
      })
      .catch(() => {})
}

const retrying = ref<string>()
const handleRerun = async (row: RecordItem) => {
  if (retrying.value) return
  retrying.value = row.id
  try {
    await ElMessageBox.confirm(`重新批改「${row.title}」整卷？`, '重新批改', { type: 'warning' })
    await practiceRerun(row.id)
    ElMessage.success('已提交重新批改，可在此查看进度')
    await fetchList()
  } catch { /* 请求错误由请求层显示 */ }
  finally { retrying.value = undefined }
}

const handleStop = async (row: RecordItem) => {
  const isProcessing = row.status === 1
  const action = isProcessing ? '停止批改' : '取消待批改'
  try {
    await ElMessageBox.confirm(`确定${action}「${row.title}」吗？${isProcessing ? '批改过程会立即中断。' : '任务将从待处理队列移除。'}${isProcessing ? '停止后可重新发起。' : ''}`, action, { type: 'warning' })
    await cancelPractice(row.id)
    ElMessage.success(`已${action}`)
    await fetchList()
  } catch { /* 请求错误由请求层显示 */ }
}

const handleRecorrect = () => {
  router.push({ name: 'ExamUpload', query: { from: 'ExamRecord', start: '1' } })
}

const realtime = usePracticeEvents(() => { if (active) void fetchList() }, studentId)
// Fallback 轮询：即使 WebSocket 已连接，有批改中/待批改记录时也每 5 秒兜底刷新一次
// （防止 WebSocket 连接成功但后端不推送事件导致数据不更新）
const fallback = setInterval(() => {
  if (active && !loading.value && recordList.value.some(row => row.status === 0 || row.status === 1)) {
    void fetchList()
  }
}, 5000)
onUnmounted(() => clearInterval(fallback))
onDeactivated(() => { active = false; listRequest++ })
// 路由保存学生筛选，详情返回、菜单跳转及浏览器前进后退使用同一状态。
function restoreStudentFilter() {
  const requested = route.query.studentId
  studentId.value = typeof requested === 'string' && /^[1-9]\d*$/.test(requested) ? requested : ''
  pageNum.value = 1
  void fetchList()
}

watch([() => route.query.studentId, recordId], () => {
  if (active && route.name === 'ExamRecord') restoreStudentFilter()
})

function changeStudent() {
  void router.push({ name: 'ExamRecord', query: { ...route.query, studentId: studentId.value || undefined } })
}

onActivated(async () => {
  active = true
  restoreStudentFilter()
  try {
    students.value = (await practiceManagedStudents()).data
  } catch { /* 请求层显示错误 */ }
})
</script>

<template>
  <div class="record-container" :class="{ 'role-workspace': useWorkspace }">
    <WorkspacePageHeader v-if="useWorkspace" :title="title" :description="isTeacher ? '上传试卷并跟踪批改进度，按学生或试卷查看结果。' : '上传纸质试卷，查看批改进度、对错和逐题解析。'">
      <el-button v-if="isStudent" @click="router.push({ name: 'StudentClassPapers' })">班级试卷与练习</el-button>
      <el-button v-if="canUpload" type="primary" @click="handleRecorrect">新建批改</el-button>
    </WorkspacePageHeader>
    <h2 v-else>{{ title }}</h2>
    <el-button v-if="fromStudentList" class="back-to-students" @click="router.push({ name: 'StudentList' })">返回学生列表</el-button>

    <PracticeDisciplineTabs v-model="discipline" @update:model-value="handleSearch" />
    <el-card class="search-card" :class="{ 'workspace-filters': useWorkspace }" :shadow="useWorkspace ? 'never' : 'always'">
      <el-form :model="searchForm" inline>
        <el-form-item v-if="students.length" label="学生">
          <el-select v-model="studentId" filterable style="width: 160px" @change="changeStudent">
            <el-option :label="user.userInfo?.role === 'SUPER_ADMIN' ? '全部记录' : '本人'" value="" />
            <el-option v-for="student in students" :key="student.id" :label="student.name" :value="student.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="试卷名称">
          <el-input v-model="searchForm.title" placeholder="输入名称关键词" clearable @keyup.enter="handleSearch" />
        </el-form-item>
        <el-form-item label="上传日期">
          <el-date-picker v-model="searchForm.dateRange" type="daterange" value-format="YYYY-MM-DD" range-separator="至" start-placeholder="开始" end-placeholder="结束" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleSearch">搜索</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-space v-if="recordId" class="record-count">
      <span>当前仅查看试卷编号 {{ recordId }}</span>
      <el-button link type="primary" @click="router.replace({ name: 'ExamRecord', query: { ...route.query, recordId: undefined } })">查看全部记录</el-button>
    </el-space>
    <!-- 列表 -->
    <el-card :shadow="useWorkspace ? 'never' : 'always'">
      <template #header>
        <div class="table-header">
          <h2 class="table-title">记录列表</h2>
          <span v-if="useWorkspace" class="record-count">共 {{ total }} 条记录</span>
          <el-button v-else-if="canUpload" type="primary" @click="handleRecorrect">新建批改</el-button>
        </div>
      </template>

      <el-table :data="recordList" v-loading="loading" border stripe>
        <el-table-column label="学生姓名" min-width="110">
          <template #default="{ row }">{{ row.studentName || '—' }}</template>
        </el-table-column>
        <el-table-column prop="subject" label="科目" width="110">
          <template #default="{ row }">{{ subjectLabels[row.subject] || row.subject }}</template>
        </el-table-column>
        <el-table-column label="考试" min-width="140">
          <template #default="{ row }">{{ row.title || row.examName }}</template>
        </el-table-column>
        <!-- 状态 -->
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.status === 2 ? (row.errorMsg?.startsWith('部分完成，') ? 'warning' : 'success') : row.status === 1 ? 'warning' : row.status === 3 ? 'danger' : 'info'">
              {{ row.status === 0 ? '待批改' : row.status === 1 ? '批改中' : row.status === 2 ? (row.errorMsg?.startsWith('部分完成，') ? '部分完成' : '已完成') : '失败' }}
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
        <el-table-column v-if="permissions.role === ROLE.SUPER_ADMIN" label="网上原卷" width="115">
          <template #default="{ row }">
            <span v-if="row.onlineReference">{{ row.onlineReference.found ? '已找到' : '未找到' }}</span>
            <span v-else>无检索记录</span>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="提交时间" width="160" />
        <el-table-column label="操作" :width="permissions.role === ROLE.SUPER_ADMIN ? 335 : 255" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" size="small" link @click="originalPracticeId = String(row.id)">查看图片</el-button>
            <el-button type="primary" size="small" link @click="handleDetail(row)" :disabled="row.status !== 2 && !(row.status === 3 && row.finishTime)">详情</el-button>
            <el-button v-if="permissions.role === ROLE.SUPER_ADMIN && !row.similarWritten && row.status === 2"
              type="primary" size="small" link @click="handleDetail(row, true)">修改结果</el-button>
            <el-button v-if="row.manageable && !row.similarWritten && (row.status === 2 || row.status === 3)" link type="warning" size="small" :loading="retrying === row.id" @click="handleRerun(row)">{{ row.status === 3 ? '重新批改' : '重跑整卷' }}</el-button>
            <el-button v-if="row.manageable && (row.status === 0 || row.status === 1)" link type="danger" size="small" @click="handleStop(row)">{{ row.status === 1 ? '停止批改' : '取消待批改' }}</el-button>
            <el-button v-if="row.manageable" type="danger" size="small" link @click="handleDelete(row)">{{ row.status === 1 ? '删除（先停止批改）' : '删除' }}</el-button>
          </template>
        </el-table-column>
      </el-table>

      <AppPagination
          v-model:current-page="pageNum"
          v-model:page-size="pageSize"
          :total="total"
          :page-sizes="[10, 20, 50]"
          @current-change="fetchList"
          @size-change="fetchList"
      />
    </el-card>
    <PracticeOriginalImages v-model="originalPracticeId" />
  </div>
</template>

<style scoped lang="scss">
.record-container {
  padding: 20px;
  max-width: 1300px;

  > h2 {
    margin: 0 0 16px 0;
  }

  .search-card {
    margin-bottom: 16px;
  }

  .table-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 8px;

    .table-title {
      font-size: 16px;
      font-weight: 600;
    }
  }

  &.role-workspace {
    padding: 0;
    max-width: 1320px;
    .search-card { margin: 0; }
    .table-title { margin: 0; font-size: 18px; }
  }
  .record-count { color: var(--el-text-color-secondary); }
}
</style>
