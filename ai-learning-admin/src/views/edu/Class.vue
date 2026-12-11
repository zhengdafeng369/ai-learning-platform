<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import { isAxiosError } from 'axios'
import TeacherAvailability from './TeacherAvailability.vue'
import { computed, reactive, ref, onMounted, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import {classPage, classSchedulePreview, classAddWithDetails, classUpdate, classDelete, classDetail} from '@/api/student'
import { teacherOptions as fetchTeacherOptions } from '@/api/teacher'
import { studentPage } from '@/api/student'
import { useUserStore } from '@/stores/modules/user'
import * as echarts from 'echarts'

const router = useRouter()
const permissions = usePermissionStore()
const canViewPlan = computed(() => !permissions.effective.hiddenPages.includes('/edu/plan'))
const userStore = useUserStore()
const teacherWorkspace = computed(() => (userStore.userInfo?.role || userStore.userInfo?.userType) === 'TEACHER')
const canManage = computed(() => ['SUPER_ADMIN', 'ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(userStore.userInfo?.role || userStore.userInfo?.userType || ''))
const loading = ref(false)
const classList = ref<any[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)

const searchForm = reactive({ className: '', gradeCode: '', status: null as number | null })

const gradeOptions = [
  { label: '一年级', value: 'G1' }, { label: '二年级', value: 'G2' }, { label: '三年级', value: 'G3' },
  { label: '四年级', value: 'G4' }, { label: '五年级', value: 'G5' }, { label: '六年级', value: 'G6' },
  { label: '初一', value: 'C1' }, { label: '初二', value: 'C2' }, { label: '初三', value: 'C3' },
  { label: '高一', value: 'H1' }, { label: '高二', value: 'H2' }, { label: '高三', value: 'H3' }
]
const classTypeOptions = [
  { label: '普通班', value: 1 }, { label: 'VIP班', value: 2 },
  { label: '一对一', value: 3 }, { label: '直播班', value: 4 }, { label: 'AI训练班', value: 5 }
]
const dialogVisible = ref(false)
const dialogTitle = ref('新建班级课程')
const saving = ref(false)
const submitError = ref('')
const mode = ref<'existing' | 'new' | 'edit' | 'students'>('existing')
const existingClassId = ref('')
const existingOptions = ref<{ id: string; className: string; gradeCode: string }[]>([])
const loadingClasses = ref(false)
const loadingDetails = ref(false)
const loadingStudents = ref(false)
let classSearch = 0
let detailRequest = 0
let studentSearch = 0

const availableTeachers = ref<{ id: string; userName: string }[]>([])
const currentTeachers = ref<{ id: string; userName: string }[]>([])
const teacherOptions = computed(() => [...new Map([...currentTeachers.value, ...availableTeachers.value]
  .map(teacher => [teacher.id, teacher])).values()])
const studentResults = ref<{ id: string; userName: string }[]>([])
const selectedStudents = ref<{ id: string; userName: string }[]>([])
const studentOptions = computed(() => [...new Map([...selectedStudents.value, ...studentResults.value]
  .map(student => [student.id, student])).values()])

const initialForm = () => ({
  id: null as string | null,
  className: '', gradeCode: '', classType: 1,
  maxStudentCount: 30, classroom: '', description: '',
  headTeacherId: '', headTeacherClassFee: 0,
  assistantTeacherId: '', assistantTeacherHourlyRate: undefined as number | undefined,
  selectedStudentIds: [] as string[],
  startDate: '', endDate: '',
  weekDays: [] as { weekDay: number; startTime: string; endTime: string }[]
})
const formData = reactive(initialForm())

const detailVisible = ref(false)
const detailData = ref<any>(null)
const barRef = ref<HTMLElement | null>(null)

const fetchTeachers = async () => {
  try {
    const res = await fetchTeacherOptions()
    availableTeachers.value = res.data.records
  } catch (e) { console.error(e) }
}

const fetchStudents = async (query = '') => {
  const request = ++studentSearch
  loadingStudents.value = true
  try {
    const res = await studentPage({ pageNum: 1, pageSize: 30, userName: query.trim() || undefined, status: 1 })
    if (request === studentSearch) studentResults.value = (res.data?.records || []).map((student: { id: string | number; userName: string }) => ({ ...student, id: String(student.id) }))
  } catch {
    if (request === studentSearch) studentResults.value = []
  } finally {
    if (request === studentSearch) loadingStudents.value = false
  }
}

const rememberSelectedStudents = (ids: string[]) => {
  selectedStudents.value = studentOptions.value.filter(student => ids.includes(student.id))
}

const fetchExistingClasses = async (query = '') => {
  const request = ++classSearch
  loadingClasses.value = true
  try {
    const res = await classPage({ pageNum: 1, pageSize: 30, className: query.trim() || undefined, status: 1 })
    if (request === classSearch) existingOptions.value = res.data.records.map(
      (row: { id: number | string; className: string; gradeCode: string }) => ({ ...row, id: String(row.id) })
    )
  } catch {
    if (request === classSearch) existingOptions.value = []
  } finally {
    if (request === classSearch) loadingClasses.value = false
  }
}

const fetchList = async () => {
  loading.value = true
  try {
    const res = await classPage({ pageNum: pageNum.value, pageSize: pageSize.value, className: searchForm.className || undefined, gradeCode: searchForm.gradeCode || undefined, status: searchForm.status })
    classList.value = res.data?.records || []
    total.value = Number(res.data?.total) || 0
    setTimeout(initBarChart, 100)
  } finally { loading.value = false }
}

const initBarChart = () => {
  if (!barRef.value || classList.value.length === 0) return
  const chart = echarts.init(barRef.value)
  chart.setOption({
    tooltip: { trigger: 'axis' },
    xAxis: { type: 'category', data: classList.value.map((c: any) => c.className) },
    yAxis: { type: 'value', name: '人数' },
    series: [
      { name: '当前', type: 'bar', data: classList.value.map((c: any) => Number(c.currentStudentCount) || 0), itemStyle: { color: '#409eff' }, barMaxWidth: 40 },
      { name: '上限', type: 'bar', data: classList.value.map((c: any) => Number(c.maxStudentCount) || 0), itemStyle: { color: '#e6a23c' }, barMaxWidth: 40 }
    ]
  })
}

const handleSearch = () => { pageNum.value = 1; fetchList() }
const handleReset = () => { Object.assign(searchForm, { className: '', gradeCode: '', status: null }); handleSearch() }

const switchMode = () => {
  detailRequest++
  loadingDetails.value = false
  existingClassId.value = ''
  selectedStudents.value = []
  currentTeachers.value = []
  Object.assign(formData, initialForm())
  if (mode.value === 'new') addLessonSlot()
}

const handleAdd = () => {
  dialogTitle.value = '新建班级课程'
  mode.value = 'existing'
  switchMode()
  dialogVisible.value = true
  void fetchExistingClasses()
  void fetchTeachers()
  void fetchStudents()
}

const loadClass = async (id: string) => {
  const request = ++detailRequest
  Object.assign(formData, initialForm())
  selectedStudents.value = []
  currentTeachers.value = []
  loadingDetails.value = Boolean(id)
  if (!id) return false
  try {
    const { data: d } = await classDetail(id)
    if (request !== detailRequest) return false
    selectedStudents.value = (d.students || []).map((student: { id: string; name: string }) => ({
      id: String(student.id), userName: student.name
    }))
    currentTeachers.value = [[d.headTeacherId, d.headTeacherName], [d.assistantTeacherId, d.assistantTeacherName]]
      .filter(([teacherId]) => teacherId).map(([teacherId, name]) => ({ id: String(teacherId), userName: name || String(teacherId) }))
    Object.assign(formData, {
      id: String(d.id), className: d.className, gradeCode: d.gradeCode || '',
      classType: Number(d.classType) || 1, maxStudentCount: Number(d.maxStudentCount ?? 30),
      classroom: d.classroom || '', description: d.description || '',
      headTeacherId: d.headTeacherId ? String(d.headTeacherId) : '',
      headTeacherClassFee: Number(d.headTeacherClassFee) || 0,
      assistantTeacherId: d.assistantTeacherId ? String(d.assistantTeacherId) : '',
      assistantTeacherHourlyRate: d.assistantTeacherHourlyRate == null ? undefined : Number(d.assistantTeacherHourlyRate),
      selectedStudentIds: selectedStudents.value.map(student => student.id),
      startDate: d.startDate || '', endDate: d.endDate || '',
      weekDays: (d.weekDays || []).map((slot: { weekDay: number; startTime: string; endTime: string }) => ({ ...slot }))

    })
    return true
  } catch {
    return false
  } finally {
    if (request === detailRequest) loadingDetails.value = false
  }
}

const handleEdit = async (row: { id: string | number }) => {
  dialogTitle.value = '编辑班级课程'
  mode.value = 'edit'
  switchMode()
  void fetchTeachers()
  void fetchStudents()
  if (await loadClass(String(row.id))) dialogVisible.value = true
}

const addStudents = async (row: { id: string | number }) => {
  dialogTitle.value = '调整班级学生'
  mode.value = 'students'
  switchMode()
  void fetchStudents()
  if (await loadClass(String(row.id))) dialogVisible.value = true
}

const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

// 默认按上一课节结束时间排下一节，跨午休时从 14:00 开始。
const lessonMinutes = 120
const lunchStart = 12 * 60
const lunchEnd = 14 * 60
function minuteOf(time: string) {
  const [hour, minute] = time.split(':').map(Number)
  return hour! * 60 + minute!
}
function formatTime(minutes: number) {
  return [Math.floor(minutes / 60), minutes % 60].map(value => String(value).padStart(2, '0')).join(':')
}
function addLessonSlot() {
  const previous = formData.weekDays.at(-1)
  let day = previous?.weekDay ?? 1
  let start = previous?.endTime ? minuteOf(previous.endTime) : 8 * 60
  if (start < lunchEnd && start + lessonMinutes > lunchStart) start = lunchEnd
  if (start + lessonMinutes >= 24 * 60) {
    day = day % 7 + 1
    start = 8 * 60
  }
  formData.weekDays.push({ weekDay: day, startTime: formatTime(start), endTime: formatTime(start + lessonMinutes) })
}
function updateLessonEnd(slot: typeof formData.weekDays[number]) {
  const end = slot.startTime ? minuteOf(slot.startTime) + lessonMinutes : NaN
  slot.endTime = end < 24 * 60 ? formatTime(end) : ''
}

const scheduleWarnings = ref<{ room: string | null; students: string[] }>()
const previewFailed = ref(false)
const previewPending = ref(false)
const previewPayload = computed(() => {
  if (!dialogVisible.value || loadingDetails.value) return null
  const { id, assistantTeacherId, classroom, startDate, endDate, selectedStudentIds, weekDays } = formData
  const studentIds = [...selectedStudentIds]
  if (mode.value === 'students') return id && studentIds.length
    ? { id, assistantTeacherId, classroom: '', studentIds } : null
  const slots = weekDays.filter(slot => slot.startTime && slot.endTime && slot.startTime < slot.endTime)
  if ((!classroom.trim() && !studentIds.length) || !startDate || !endDate || endDate < startDate || !slots.length) return null
  return { id, assistantTeacherId, classroom, studentIds, startDate, endDate, weekDays: slots.map(slot => ({ ...slot })) }
})
// 等输入稳定后再查，切换教室、时间或学生时丢弃旧请求的结果。
const retryPreview = ref(0)
watch([previewPayload, retryPreview], ([payload], _previous, onCleanup) => {
  scheduleWarnings.value = undefined
  previewFailed.value = false
  previewPending.value = Boolean(payload)
  if (!payload) return
  let current = true
  const timer = setTimeout(async () => {
    try {
      const { data } = await classSchedulePreview(payload)
      if (current) scheduleWarnings.value = data
    } catch {
      if (current) previewFailed.value = true
    } finally {
      if (current) previewPending.value = false
    }
  }, 300)
  onCleanup(() => {
    current = false
    clearTimeout(timer)
  })
})

const handleSubmit = async () => {
  if (loadingDetails.value || saving.value) return
  submitError.value = ''
  if (scheduleWarnings.value?.students.length) {
    ElMessage.warning('请先处理学生的排课冲突')
    return
  }
  if (mode.value === 'existing' && !formData.id) { ElMessage.warning('请选择已有班级'); return }
  if (!formData.className.trim()) { ElMessage.warning('请输入班级名称'); return }
  if (mode.value === 'new' && !formData.gradeCode) { ElMessage.warning('请选择年级'); return }
  if (mode.value !== 'students' && !formData.assistantTeacherId) { ElMessage.warning('请选择任课教师'); return }
  if (mode.value !== 'students' && formData.assistantTeacherHourlyRate == null) { ElMessage.warning('请输入单节课费用'); return }
  if (formData.maxStudentCount > 0 && formData.selectedStudentIds.length > formData.maxStudentCount) { ElMessage.warning('所选学生人数超过班级上限'); return }
  if (mode.value !== 'students' && formData.weekDays.length &&
      (!formData.startDate || !formData.endDate || formData.endDate < formData.startDate ||
        formData.weekDays.some(slot => !slot.startTime || !slot.endTime || slot.endTime <= slot.startTime))) {
    ElMessage.warning('请填写有效的课程日期和每节课起止时间')
    return
  }
  saving.value = true
  try {
    const submitData = {
      className: formData.className.trim(), gradeCode: formData.gradeCode, classType: formData.classType,
      maxStudentCount: formData.maxStudentCount, classroom: formData.classroom, description: formData.description,
      headTeacherId: formData.headTeacherId || '', headTeacherClassFee: formData.headTeacherClassFee,
      assistantTeacherId: formData.assistantTeacherId, assistantTeacherHourlyRate: formData.assistantTeacherHourlyRate,
      studentIds: formData.selectedStudentIds, startDate: formData.startDate || null,
      endDate: formData.endDate || null, weekDays: formData.weekDays
    }
    if (mode.value === 'students' && formData.id) await classUpdate(formData.id, { studentIds: formData.selectedStudentIds })
    else if (mode.value === 'edit' && formData.id) await classUpdate(formData.id, submitData)
    else await classAddWithDetails({ ...submitData, id: formData.id })
    ElMessage.success(mode.value === 'new' ? '班级课程已创建' : '班级课程已保存')
    dialogVisible.value = false
    await fetchList()
  } catch (error) {
    const body = isAxiosError<{ message?: string; msg?: string }>(error) ? error.response?.data : undefined
    submitError.value = body?.message || body?.msg || (error instanceof Error ? error.message : '') || '班级课程保存失败'
  } finally {
    saving.value = false
  }
}

const handleDelete = (row: any) => {
  ElMessageBox.confirm(`确定删除「${row.className}」？`, '确认', { type: 'warning' })
      .then(async () => { await classDelete(String(row.id)); ElMessage.success('删除成功'); fetchList() })
      .catch(() => {})
}

const handleDetail = async (row: any) => {
  try {
    const res = await classDetail(String(row.id));
    detailData.value = res.data;
    detailVisible.value = true
  } catch (e) { console.error(e) }
}

// 跳转到课程计划页面
const handleSchedule = (row: any) => {
  router.push({
    path: '/edu/plan',
    query: {
      classId: String(row.id),
      className: row.className
    }
  })
}

const getGradeLabel = (code: string) => gradeOptions.find(g => g.value === code)?.label || code
const getClassTypeLabel = (t: number | string) => classTypeOptions.find(c => c.value === Number(t))?.label || ''
const getStatusTag = (s: number | string) => {
  if (Number(s) === 0) return { text: '已停用', type: 'danger' as const }
  if (Number(s) === 1) return { text: '正常', type: 'success' as const }
  if (Number(s) === 2) return { text: '已结课', type: 'info' as const }
  return { text: '未知', type: '' as const }
}

onMounted(fetchList)
</script>

<template>
  <div class="class-container" :class="{ 'role-workspace': teacherWorkspace }">
    <WorkspacePageHeader v-if="teacherWorkspace" title="我的班级" description="查看任教班级、学生名单和课程计划。">
      <template v-if="canViewPlan" #default>
        <el-button @click="router.push({ name: 'EduPlan' })">全部课程计划</el-button>
      </template>
    </WorkspacePageHeader>
    <el-card v-if="classList.length > 0" class="class-statistics" :shadow="teacherWorkspace ? 'never' : 'hover'">
      <template #header><span class="card-title">班级人数统计</span></template>
      <div ref="barRef" style="height:280px" />
    </el-card>

    <el-card class="search-card" :class="{ 'workspace-filters': teacherWorkspace }" :shadow="teacherWorkspace ? 'never' : 'hover'">
      <el-form :model="searchForm" inline>
        <el-form-item label="班级"><el-input v-model="searchForm.className" clearable style="width:180px" /></el-form-item>
        <el-form-item label="年级"><el-select v-model="searchForm.gradeCode" clearable style="width:120px"><el-option v-for="g in gradeOptions" :key="g.value" :label="g.label" :value="g.value" /></el-select></el-form-item>
        <el-form-item label="状态"><el-select v-model="searchForm.status" clearable style="width:100px"><el-option label="正常" :value="1" /><el-option label="已停用" :value="0" /><el-option label="已结课" :value="2" /></el-select></el-form-item>
        <el-form-item><el-button type="primary" @click="handleSearch">搜索</el-button><el-button @click="handleReset">重置</el-button></el-form-item>
      </el-form>
    </el-card>

    <el-card class="roster-card" :shadow="teacherWorkspace ? 'never' : 'hover'">
      <div class="table-header">
        <h2 v-if="teacherWorkspace" class="table-title">班级列表</h2>
        <span v-if="teacherWorkspace" class="roster-count">共 {{ total }} 个班级</span>
        <span v-else class="table-title">班级课程（共 {{ total }} 个）</span>
        <div v-if="!teacherWorkspace" class="class-header-actions">
          <el-button v-if="canViewPlan" @click="router.push({ name: 'EduPlan' })">全部课程计划</el-button>
          <el-button v-if="canManage" type="primary" @click="handleAdd()">新建班级课程</el-button>
        </div>
      </div>
      <el-table :data="classList" v-loading="loading" border stripe>
        <el-table-column prop="className" label="班级" min-width="140" />
        <el-table-column label="年级" width="70"><template #default="{row}">{{ getGradeLabel(row.gradeCode) }}</template></el-table-column>
        <el-table-column label="类型" width="80"><template #default="{row}">{{ getClassTypeLabel(row.classType) }}</template></el-table-column>
        <el-table-column label="人数" width="80"><template #default="{row}">{{ row.currentStudentCount }}/{{ row.maxStudentCount }}</template></el-table-column>
        <el-table-column label="班主任费" width="80"><template #default="{row}">¥{{ row.classFee || 0 }}</template></el-table-column>
        <el-table-column label="课时费" width="80"><template #default="{row}">¥{{ row.hourlyRate || 0 }}</template></el-table-column>
        <el-table-column label="状态" width="70"><template #default="{row}"><el-tag :type="getStatusTag(row.status).type" size="small">{{ getStatusTag(row.status).text }}</el-tag></template></el-table-column>
        <el-table-column prop="startDate" label="开课日期" width="120">
          <template #default="{ row }">{{ row.startDate || '—' }}</template>
        </el-table-column>
        <el-table-column prop="endDate" label="结束日期" width="120">
          <template #default="{ row }">{{ row.endDate || '—' }}</template>
        </el-table-column>
        <el-table-column label="操作" :width="teacherWorkspace ? (canViewPlan ? 156 : 88) : 320" fixed="right">
          <template #default="{row}">
            <el-button type="primary" size="small" link @click="handleDetail(row)">详情</el-button>
            <el-button type="primary" size="small" link v-if="canManage" @click="handleEdit(row)">编辑</el-button>
            <el-button type="primary" size="small" link v-if="canManage" @click="addStudents(row)">增减学生</el-button>
            <el-button v-if="canViewPlan" type="success" size="small" link @click="handleSchedule(row)">课程计划</el-button>
            <el-button type="danger" size="small" link v-if="canManage" @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <AppPagination v-model:current-page="pageNum" v-model:page-size="pageSize" :total="total" :page-sizes="[10,20,50]" />
    </el-card>

    <!-- ===== 详情弹窗：只显示班级基本信息 ===== -->
    <el-dialog v-model="detailVisible" title="班级详情" width="min(600px, 94vw)" destroy-on-close>
      <el-descriptions v-if="detailData" :column="2" border>
        <el-descriptions-item label="班级名称">{{ detailData.className }}</el-descriptions-item>
        <el-descriptions-item label="编码">{{ detailData.classCode || '-' }}</el-descriptions-item>
        <el-descriptions-item label="年级">{{ getGradeLabel(detailData.gradeCode) }}</el-descriptions-item>
        <el-descriptions-item label="类型">{{ getClassTypeLabel(detailData.classType) }}</el-descriptions-item>
        <el-descriptions-item label="人数">{{ detailData.currentStudentCount }}/{{ detailData.maxStudentCount }}</el-descriptions-item>
        <el-descriptions-item label="状态"><el-tag :type="getStatusTag(detailData.status).type" size="small">{{ getStatusTag(detailData.status).text }}</el-tag></el-descriptions-item>
        <el-descriptions-item label="教室">{{ detailData.classroom || '-' }}</el-descriptions-item>
        <el-descriptions-item label="班主任">{{ detailData.headTeacherName || '-' }}</el-descriptions-item>
        <el-descriptions-item label="带班费">¥{{ detailData.headTeacherClassFee || 0 }}/班</el-descriptions-item>
        <el-descriptions-item label="任课老师">{{ detailData.assistantTeacherName || '-' }}</el-descriptions-item>
        <el-descriptions-item label="课时费">¥{{ detailData.assistantTeacherHourlyRate || 0 }}/节</el-descriptions-item>
        <el-descriptions-item label="班级学生" :span="2">
          <el-space v-if="detailData.students?.length" wrap>
            <el-tag v-for="student in detailData.students" :key="student.id" type="info">{{ student.name }}</el-tag>
          </el-space>
          <span v-else>{{ detailData.studentNames || '暂无学生' }}</span>
        </el-descriptions-item>

        <el-descriptions-item label="有效期">{{ detailData.startDate || '-' }} ~ {{ detailData.endDate || '-' }}</el-descriptions-item>
        <el-descriptions-item label="介绍" :span="2">{{ detailData.description || '-' }}</el-descriptions-item>
        <el-descriptions-item label="创建时间">{{ detailData.createTime || '-' }}</el-descriptions-item>
      </el-descriptions>
      <template #footer>
        <el-button type="primary" @click="detailVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- ===== 编辑弹窗：只编辑班级信息 ===== -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="750px" :close-on-click-modal="false"
      destroy-on-close @closed="submitError = ''">
      <el-alert v-if="submitError" :title="submitError" type="error" show-icon :closable="false"
        style="margin-bottom: 16px" />
      <el-form :model="formData" label-width="110px" v-loading="loadingDetails">
        <template v-if="mode !== 'edit' && mode !== 'students'">
          <el-form-item label="班级来源">
            <el-radio-group v-model="mode" @change="switchMode">
              <el-radio-button value="existing">选择已有班级</el-radio-button>
              <el-radio-button value="new">新建班级</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item v-if="mode === 'existing'" label="选择班级" required>
            <el-select v-model="existingClassId" clearable filterable remote reserve-keyword
                       :remote-method="fetchExistingClasses" :loading="loadingClasses"
                       placeholder="输入班级名称搜索" style="width:100%" @change="loadClass">
              <el-option v-for="cls in existingOptions" :key="cls.id"
                         :label="cls.gradeCode ? `${cls.className} · ${getGradeLabel(cls.gradeCode)}` : cls.className"
                         :value="cls.id" />
            </el-select>
          </el-form-item>
        </template>
        <template v-if="mode !== 'existing' || formData.id">
        <template v-if="mode !== 'students'">
        <el-divider content-position="left">班级信息</el-divider>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="班级名称" required><el-input v-model="formData.className" :disabled="mode === 'existing'" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="年级" required><el-select v-model="formData.gradeCode" :disabled="mode === 'existing'" style="width:100%"><el-option v-for="g in gradeOptions" :key="g.value" :label="g.label" :value="g.value" /></el-select></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="班级类型"><el-select v-model="formData.classType" :disabled="mode === 'existing'" style="width:100%"><el-option v-for="t in classTypeOptions" :key="t.value" :label="t.label" :value="t.value" /></el-select></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="最大人数"><el-input-number v-model="formData.maxStudentCount" :disabled="mode === 'existing'" :min="1" style="width:100%" /></el-form-item></el-col>
        </el-row>
        <el-form-item label="教室"><el-input v-model="formData.classroom" :disabled="mode === 'existing'" /></el-form-item>

        <el-divider content-position="left">教师与费用</el-divider>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="班主任"><el-select v-model="formData.headTeacherId" filterable clearable style="width:100%"><el-option v-for="t in teacherOptions" :key="t.id" :label="t.userName" :value="t.id" /></el-select></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="带班费(元/班)"><el-input-number v-model="formData.headTeacherClassFee" :min="0" :step="10" style="width:100%" /></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="任课教师" required><el-select v-model="formData.assistantTeacherId" filterable clearable style="width:100%"><el-option v-for="t in teacherOptions" :key="t.id" :label="t.userName" :value="t.id" /></el-select></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="单节课费用" required><el-input-number v-model="formData.assistantTeacherHourlyRate" :min="0" :max="99999999.99" :precision="2" :step="10" style="width:100%"><template #suffix>元/节</template></el-input-number></el-form-item></el-col>
        </el-row>

        <el-divider content-position="left">课程时间</el-divider>
        <el-form-item label="开课和结束日期">
          <el-space wrap>
            <el-date-picker v-model="formData.startDate" type="date" value-format="YYYY-MM-DD" placeholder="开课日期" />
            <el-date-picker v-model="formData.endDate" type="date" value-format="YYYY-MM-DD" placeholder="结束日期" />
          </el-space>
        </el-form-item>
        <el-form-item v-for="(slot, index) in formData.weekDays" :key="index" :label="`每周时间 ${index + 1}`">
          <el-space wrap>
            <el-select v-model="slot.weekDay" style="width: 92px">
              <el-option v-for="(day, i) in weekdays" :key="day" :label="day" :value="i + 1" />
            </el-select>
            <el-time-picker v-model="slot.startTime" format="HH:mm" value-format="HH:mm" placeholder="开始" style="width:115px" @change="updateLessonEnd(slot)" />
            <el-time-picker v-model="slot.endTime" format="HH:mm" value-format="HH:mm" placeholder="结束" style="width:115px" disabled />
            <el-button type="danger" link @click="formData.weekDays.splice(index, 1)">移除</el-button>
          </el-space>
        </el-form-item>
        <el-form-item>
          <el-button @click="addLessonSlot">添加每周上课时间</el-button>
        </el-form-item>
        <el-alert v-if="scheduleWarnings?.room" type="warning" show-icon :closable="false"
          title="教室已被占用，仍可保存"
          :description="scheduleWarnings.room" style="margin-bottom: 16px" />
        <el-form-item v-if="dialogVisible && canViewPlan && formData.assistantTeacherId">
          <TeacherAvailability :teacher-id="formData.assistantTeacherId" :class-id="formData.id"
            :from="formData.startDate || ''" :to="formData.endDate || ''" :slots="formData.weekDays" />
        </el-form-item>
        <el-form-item label="班级介绍"><el-input v-model="formData.description" :disabled="mode === 'existing'" type="textarea" :rows="3" /></el-form-item>
        </template>

        <el-divider content-position="left">班级学生</el-divider>
        <el-form-item label="选择学生">
          <el-select v-model="formData.selectedStudentIds" multiple filterable remote :remote-method="fetchStudents" :loading="loadingStudents"
                     placeholder="输入本机构学生姓名搜索" style="width:100%" @change="rememberSelectedStudents">
            <el-option v-for="s in studentOptions" :key="s.id" :label="s.userName" :value="s.id" />
          </el-select>
        </el-form-item>
        <el-alert v-if="scheduleWarnings?.students.length" type="error" show-icon :closable="false"
          title="学生上课时间冲突，请调整时间或移除冲突学生">
          <div v-for="warning in scheduleWarnings.students" :key="warning">{{ warning }}</div>
        </el-alert>
        <span v-if="previewPending" role="status">正在检查教室和学生课表…</span>
        <el-alert v-if="previewFailed" type="warning" title="暂时无法检查课表" :closable="false">
          <el-button link type="primary" @click="retryPreview++">重试</el-button>
        </el-alert>
        </template>
      </el-form>
      <template #footer><el-button @click="dialogVisible=false">取消</el-button><el-button type="primary" :loading="saving" :disabled="loadingDetails || (mode === 'existing' && !formData.id)" @click="handleSubmit">确定</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss" src="./Class.scss"></style>