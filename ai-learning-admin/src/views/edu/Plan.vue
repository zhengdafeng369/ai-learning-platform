<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import TeacherAvailabilityEditor from './TeacherAvailabilityEditor.vue'
import { computed, onActivated, onDeactivated, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import { ElMessage, ElMessageBox } from 'element-plus'
import { planStudents, planPage, planTeacherOptions, planTeachers, scheduleUpdate } from '@/api/course'
import type { CourseSchedule, PlanStudent, PlanTeacher } from '@/api/course'
import { recordPage } from '@/api/classRecord'
import { classGeneratePlan, classPage } from '@/api/student'
import { useUserStore } from '@/stores/modules/user'

type Plan = Omit<CourseSchedule, 'id' | 'classId' | 'teacherId' | 'studentId' | 'planDate'> & {
  id: string; classId?: string; teacherId?: string; studentId?: string; planDate: string
}
type Action = 'LEAVE' | 'RESCHEDULE' | 'CANCEL'
type ClassOption = { id: string; className: string }

const route = useRoute()
const router = useRouter()
const permissions = usePermissionStore()
const canReturnToClass = computed(() => permissions.menuList.some(item =>
  item.path === '/edu/class' || item.children?.some(child => child.path === '/edu/class')))
function returnToClass() {
  const previous = router.options.history.state.back
  if (typeof previous === 'string' && router.resolve(previous).name === 'EduClass') router.back()
  else void router.push({ name: 'EduClass' })
}

const user = useUserStore()
const role = computed(() => user.userInfo?.role || localStorage.getItem('role') || '')
const admin = computed(() => ['SUPER_ADMIN', 'ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(role.value))
const statusOptions = {
  0: { label: '待上课', type: 'info' },
  1: { label: '已签到', type: 'warning' },
  2: { label: '已取消', type: 'danger' },
  4: { label: '已完成', type: 'success' }
} as const
const actionLabels = { LEAVE: '登记或调整请假', RESCHEDULE: '调课', CANCEL: '取消课程' }
const operationLabels: Record<string, string> = { ...actionLabels, LEAVE: '学生请假', START: '签到上课', COMPLETE: '确认下课' }
const filters = reactive({ classId: '', teacherId: '', dateRange: null as [string, string] | null, status: undefined as number | undefined })
const applied = ref({ ...filters })
const classOptions = ref<ClassOption[]>([])
const classesLoading = ref(false)
const filterTeachers = ref<PlanTeacher[]>([])
const filterTeachersLoading = ref(false)
const pageNum = ref(1)
const pageSize = ref(10)
const rows = ref<Plan[]>([])
const total = ref(0)
const loading = ref(false)
const failed = ref(false)
const busy = ref(false)
const detail = ref<Plan>()
const detailVisible = ref(false)
const roster = ref<PlanStudent[]>([])
const rosterLoading = ref(false)
const rosterFailed = ref(false)
const enrolled = computed(() => roster.value.filter(student => student.enrolled))
const onLeave = computed(() => roster.value.filter(student => student.onLeave))
const latestLeave = computed(() => {
  const ids = detail.value?.latestLeaveStudentIds
  if (ids == null) return onLeave.value.length === 1 ? onLeave.value : []
  const changed = new Set(ids.split(',').filter(Boolean))
  return roster.value.filter(student => changed.has(student.id))
})
let detailSequence = 0
const operationColors: Record<string, 'warning' | 'primary' | 'danger' | 'success'> = {
  LEAVE: 'warning', RESCHEDULE: 'primary', CANCEL: 'danger', START: 'success', COMPLETE: 'success'
}
const recordPlan = ref<Plan>()
const recordVisible = ref(false)
const recordLoading = ref(false)
const recordFailed = ref(false)
const recordPageNum = ref(1)
const recordTotal = ref(0)
type Attendance = { id: string; studentName?: string; status: number; actualStartTime?: string; actualEndTime?: string }
const attendance = ref<Attendance[]>([])
const attendanceLabels: Record<number, string> = { 0: '待上课', 1: '已签到', 2: '已完成', 3: '已取消', 4: '学生请假', 5: '待调课或取消', 6: '缺勤' }
let recordSequence = 0
const selected = ref<Plan>()
const action = ref<Action>('LEAVE')
const actionVisible = ref(false)
const optionsLoading = ref(false)
const optionsFailed = ref(false)
const teachers = ref<PlanTeacher[]>([])
const students = ref<PlanStudent[]>([])
const form = reactive({ reason: '', studentIds: [] as string[], planDate: '', startTime: '', endTime: '',
  teacherId: '', classroom: '' })
let listSequence = 0
let classSequence = 0
let optionSequence = 0

const fromClass = computed(() => typeof route.query.classId === 'string' ? route.query.classId : '')
const classLabel = computed(() => classOptions.value.find(item => item.id === applied.value.classId)?.className || '')
const canGenerate = computed(() => admin.value && Boolean(applied.value.classId) && !applied.value.dateRange &&
  !applied.value.teacherId && applied.value.status == null && !loading.value && !failed.value && total.value === 0)
const today = () => new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format()
const time = (value: string) => value?.slice(0, 5) || '—'
const timeClass = (row: Plan) => row.timeChanged || row.legacyAdjustment ? 'assignment-changed' : 'assignment-planned'
const teacherClass = (row: Plan) => row.teacherChanged || row.legacyAdjustment ? 'assignment-changed' : undefined
const statusOf = (value: number) => Number(value) === 3
  ? { label: '待调课或取消', type: 'warning' as const }
  : statusOptions[Number(value) as keyof typeof statusOptions] || { label: '未知', type: 'info' as const }

async function searchClasses(keyword = '') {
  if (!admin.value) return
  const seq = ++classSequence
  classesLoading.value = true
  try {
    const response = await classPage({ pageNum: 1, pageSize: 40, className: keyword.trim() || undefined })
    if (seq !== classSequence) return
    const selectedClass = classOptions.value.find(row => row.id === filters.classId)
    const options: ClassOption[] = (response.data?.records || []).map((row: ClassOption) =>
      ({ id: String(row.id), className: row.className }))
    if (selectedClass && !options.some(row => row.id === selectedClass.id)) options.unshift(selectedClass)
    classOptions.value = options
  } catch { /* 请求层显示错误 */ }
  finally { if (seq === classSequence) classesLoading.value = false }
}

async function loadFilterTeachers() {
  if (!admin.value || filterTeachersLoading.value) return
  filterTeachersLoading.value = true
  try { filterTeachers.value = (await planTeacherOptions()).data || [] }
  catch { filterTeachers.value = [] }
  finally { filterTeachersLoading.value = false }
}

async function fetchPlans(background = false) {
  const seq = ++listSequence
  if (!background) loading.value = true
  failed.value = false
  try {
    const response = await planPage({ pageNum: pageNum.value, pageSize: pageSize.value,
      classId: applied.value.classId || undefined, teacherId: applied.value.teacherId || undefined,
      status: applied.value.status,
      startDate: applied.value.dateRange?.[0], endDate: applied.value.dateRange?.[1] })
    if (seq !== listSequence) return
    rows.value = (response.data?.records || []).flatMap(row => row.id == null || !row.planDate ? [] : [{
      ...row, id: String(row.id), classId: row.classId == null ? undefined : String(row.classId),
      teacherId: row.teacherId == null ? undefined : String(row.teacherId),
      studentId: row.studentId == null ? undefined : String(row.studentId), planDate: row.planDate
    }])
    if (background && detailVisible.value && detail.value) {
      const selected = rows.value.find(row => row.id === detail.value?.id)
      if (selected && (selected.status !== detail.value.status || selected.operateTime !== detail.value.operateTime
          || selected.leaveStudentIds !== detail.value.leaveStudentIds)) void showDetails(selected)
    }
    total.value = Number(response.data?.total) || 0
    if (!rows.value.length && total.value > 0 && pageNum.value > 1) {
      pageNum.value = Math.ceil(total.value / pageSize.value)
      await fetchPlans()
    }
  } catch {
    if (seq === listSequence) {
      rows.value = []
      total.value = 0
      failed.value = true
    }
  } finally {
    if (seq === listSequence) loading.value = false
  }
}

function search() {
  applied.value = { ...filters }
  pageNum.value = 1
  void fetchPlans()
}
function reset() {
  Object.assign(filters, { classId: '', teacherId: '', dateRange: null, status: undefined })
  search()
}
watch(() => route.name === 'EduPlan' ? fromClass.value : null, id => {
  if (id == null) return
  const name = typeof route.query.className === 'string' ? route.query.className : ''
  if (id && name && !classOptions.value.some(row => row.id === id)) {
    classOptions.value.unshift({ id, className: name })
  }
  Object.assign(filters, { classId: id, teacherId: '', dateRange: null, status: undefined })
  search()
  void searchClasses()
  void loadFilterTeachers()
}, { immediate: true })

async function generatePlans() {
  if (busy.value || !canGenerate.value) return
  busy.value = true
  try {
    await ElMessageBox.confirm('根据该班级的日期范围和每周排课设置生成课程计划？', '生成课程计划')
    await classGeneratePlan(applied.value.classId)
    await fetchPlans()
    if (total.value) ElMessage.success('课程计划已生成')
    else if (!failed.value) ElMessage.info('该班级的排课模板没有匹配的未来课程日期')
  } catch { /* 取消确认或请求失败 */ }
  finally { busy.value = false }
}

async function openAction(row: Plan, operation: Action) {
  const seq = ++optionSequence
  selected.value = row
  action.value = operation
  students.value = []
  teachers.value = []
  optionsFailed.value = false
  optionsLoading.value = operation !== 'CANCEL'
  Object.assign(form, { reason: '', studentIds: [], planDate: row.planDate, startTime: time(row.startTime),
    endTime: time(row.endTime), teacherId: row.teacherId || '', classroom: row.classroom || '' })
  actionVisible.value = true
  try {
    if (operation === 'LEAVE') {
      const response = await planStudents(row.id)
      if (seq === optionSequence) {
        students.value = (response.data || []).filter(item => item.enrolled)
        form.studentIds = students.value.filter(item => item.onLeave).map(item => item.id)
      }
    }
    if (operation === 'RESCHEDULE') {
      const response = await planTeachers(row.id)
      if (seq === optionSequence) {
        teachers.value = response.data || []
        if (row.teacherId && !teachers.value.some(item => item.id === row.teacherId)) form.teacherId = ''
      }
    }
  } catch {
    if (seq === optionSequence) optionsFailed.value = true
  } finally {
    if (seq === optionSequence) optionsLoading.value = false
  }
}

async function submitAction() {
  const row = selected.value
  if (!row || busy.value || optionsLoading.value) return
  const reason = form.reason.trim()
  if (!reason) { ElMessage.warning('请填写操作原因'); return }
  if (action.value === 'RESCHEDULE' && (!form.planDate || !form.startTime || !form.endTime ||
      form.endTime <= form.startTime || !form.teacherId)) {
    ElMessage.warning('请选择授课教师、日期和有效的上课时间')
    return
  }
  if (action.value === 'RESCHEDULE' && form.planDate === row.planDate && form.startTime === time(row.startTime) &&
      form.endTime === time(row.endTime) && form.teacherId === row.teacherId && form.classroom.trim() === (row.classroom || '')) {
    ElMessage.warning('请至少修改一项课程安排')
    return
  }
  busy.value = true
  try {
    await scheduleUpdate(row.id, { operateType: action.value, operateReason: reason,
      ...(action.value === 'LEAVE' ? { leaveStudentIds: form.studentIds.join(','), replaceLeaveStudents: true } : {}),
      ...(action.value === 'RESCHEDULE' ? { planDate: form.planDate, startTime: form.startTime,
        endTime: form.endTime, teacherId: form.teacherId, classroom: form.classroom.trim() } : {}) })
    actionVisible.value = false
    ElMessage.success('操作已保存')
    await fetchPlans()
  } catch { /* 保留表单，便于修改冲突安排 */ }
  finally { busy.value = false }
}

async function changeStatus(row: Plan, operation: 'START' | 'COMPLETE') {
  if (busy.value) return
  busy.value = true
  const start = operation === 'START'
  try {
    await ElMessageBox.confirm(start ? '确认开始上课？签到后会生成本节课的上课记录。' : '确认本节课已结束？',
      start ? '签到上课' : '确认下课')
    await scheduleUpdate(row.id, { operateType: operation })
    ElMessage.success(start ? '已签到并生成上课记录' : '课程已完成')
    await fetchPlans()
  } catch { /* 取消确认或请求失败 */ }
  finally { busy.value = false }
}

async function showDetails(row: Plan) {
  const seq = ++detailSequence
  detail.value = row
  roster.value = []
  rosterFailed.value = false
  rosterLoading.value = true
  detailVisible.value = true
  try {
    const response = await planStudents(row.id)
    if (seq === detailSequence) roster.value = response.data || []
  } catch {
    if (seq === detailSequence) rosterFailed.value = true
  } finally {
    if (seq === detailSequence) rosterLoading.value = false
  }
}

async function loadRecords() {
  if (!recordPlan.value) return
  const seq = ++recordSequence
  recordLoading.value = true
  recordFailed.value = false
  try {
    const response = await recordPage({ scheduleId: recordPlan.value.id, pageNum: recordPageNum.value, pageSize: 10 })
    if (seq !== recordSequence) return
    attendance.value = response.data?.records || []
    recordTotal.value = Number(response.data?.total) || 0
  } catch {
    if (seq === recordSequence) {
      attendance.value = []
      recordTotal.value = 0
      recordFailed.value = true
    }
  } finally { if (seq === recordSequence) recordLoading.value = false }
}

function showRecords(row: Plan) {
  recordPlan.value = row
  recordPageNum.value = 1
  attendance.value = []
  recordTotal.value = 0
  recordVisible.value = true
  void loadRecords()
}
let refreshTimer: number | undefined
function refreshVisiblePlans() {
  if (route.name === 'EduPlan' && !document.hidden && !loading.value && !busy.value) void fetchPlans(true)
}
onActivated(() => {
  window.addEventListener('focus', refreshVisiblePlans)
  refreshTimer = window.setInterval(refreshVisiblePlans, 15000)
})
onDeactivated(() => {
  window.clearInterval(refreshTimer)
  window.removeEventListener('focus', refreshVisiblePlans)
})
</script>

<template>
  <section class="plans responsive-admin-list">
    <header class="page-head">
      <div>
        <h2>课程计划</h2>
        <p>{{ classLabel || (admin ? '查看班级和个人排课，管理每节课的安排。' : '查看任课计划，签到并确认下课。') }}</p>
      </div>
      <div class="head-actions">
        <TeacherAvailabilityEditor v-if="admin && !permissions.effective.readOnlyPages.includes('/edu/plan')" />
        <el-button v-if="canReturnToClass" @click="returnToClass">返回班级课程</el-button>
        <el-button v-if="canGenerate" type="primary" :loading="busy" @click="generatePlans">生成课程计划</el-button>
      </div>
    </header>

    <el-card shadow="never">
      <el-form inline :model="filters" class="filters" @submit.prevent="search">
        <el-form-item v-if="admin" label="班级">
          <el-select v-model="filters.classId" filterable remote clearable placeholder="全部班级"
                     :remote-method="searchClasses" :loading="classesLoading">
            <el-option v-for="item in classOptions" :key="item.id" :label="item.className" :value="item.id" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="admin" label="授课教师">
          <el-select v-model="filters.teacherId" filterable clearable placeholder="全部授课教师"
                     :loading="filterTeachersLoading">
            <el-option v-for="teacher in filterTeachers" :key="teacher.id" :value="teacher.id"
                       :label="role === 'SUPER_ADMIN' && teacher.tenantName ? teacher.name + ' · ' + teacher.tenantName : teacher.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="课程日期">
          <el-date-picker v-model="filters.dateRange" type="daterange" value-format="YYYY-MM-DD"
                          range-separator="至" start-placeholder="开始日期" end-placeholder="结束日期" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="filters.status" clearable placeholder="全部状态">
            <el-option v-for="(entry, value) in statusOptions" :key="value" :label="entry.label" :value="Number(value)" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" native-type="submit">查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>

      <el-alert v-if="failed" title="课程计划加载失败，请重新查询。" type="error" :closable="false" />
      <el-table v-loading="loading" :data="rows" row-key="id" stripe empty-text="暂无符合条件的课程">
        <el-table-column label="上课日期" width="120">
          <template #default="{ row }"><span :class="timeClass(row)">{{ row.planDate }}</span></template>
        </el-table-column>
        <el-table-column label="时间" width="134">
          <template #default="{ row }"><span :class="timeClass(row)">{{ time(row.startTime) }} – {{ time(row.endTime) }}</span></template>
        </el-table-column>
        <el-table-column prop="courseName" label="课程" min-width="160" />
        <el-table-column label="学生姓名" min-width="160">
          <template #default="{ row }">{{ row.studentNames?.join('、') || '—' }}</template>
        </el-table-column>
        <el-table-column prop="teacherName" label="教师" min-width="108">
          <template #default="{ row }"><span :class="teacherClass(row)">{{ row.teacherName || '—' }}</span></template>
        </el-table-column>
        <el-table-column label="教室" width="95">
          <template #default="{ row }">{{ row.classroom || '—' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="95">
          <template #default="{ row }"><el-tag :type="statusOf(row.status).type">{{ statusOf(row.status).label }}</el-tag></template>
        </el-table-column>
        <el-table-column label="操作" width="248">
          <template #default="{ row }">
            <div class="table-row-actions">
              <el-button link type="primary" @click="showDetails(row)">详情</el-button>
              <el-tooltip v-if="Number(row.status) === 0" :disabled="row.planDate <= today()" content="到上课日期后可签到">
                <span><el-button link type="success" :disabled="busy || row.planDate > today()" @click="changeStatus(row, 'START')">签到上课</el-button></span>
              </el-tooltip>
              <el-button v-if="Number(row.status) === 1" link type="success" :disabled="busy" @click="changeStatus(row, 'COMPLETE')">确认下课</el-button>
              <el-button v-if="admin && [0, 1].includes(Number(row.status)) && (row.classId || row.studentId)"
                         link type="warning" :disabled="busy" @click="openAction(row, 'LEAVE')">学生请假</el-button>
              <el-button v-if="admin && [0, 3].includes(Number(row.status))" link type="primary" :disabled="busy" @click="openAction(row, 'RESCHEDULE')">调课</el-button>
              <el-button v-if="admin && [0, 3].includes(Number(row.status))" link type="danger" :disabled="busy" @click="openAction(row, 'CANCEL')">取消课程</el-button>
              <el-button v-if="[1, 4].includes(Number(row.status))" link type="primary" @click="showRecords(row)">上课记录</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
      <AppPagination v-model:current-page="pageNum" v-model:page-size="pageSize" :total="total"
                     :page-sizes="[10, 20, 50]"
                     @current-change="fetchPlans" @size-change="pageNum = 1; fetchPlans()" />
    </el-card>

    <el-dialog v-model="detailVisible" title="课程详情" width="min(560px, 94vw)">
      <el-descriptions v-if="detail" :column="1" border>
        <el-descriptions-item label="课程">{{ detail.courseName }}</el-descriptions-item>
        <el-descriptions-item label="课程时间">
          <span :class="timeClass(detail)">{{ detail.planDate }}　{{ time(detail.startTime) }} – {{ time(detail.endTime) }}</span>
          <el-tag v-if="detail.timeChanged" class="assignment-tag" type="danger" size="small">时间已调整</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="授课教师">
          <span :class="teacherClass(detail)">{{ detail.teacherName || '—' }}</span>
          <el-tag v-if="detail.teacherChanged" class="assignment-tag" type="danger" size="small">教师已调整</el-tag>
        </el-descriptions-item>
        <el-descriptions-item v-if="detail.legacyAdjustment" label="历史调课">
          <span class="assignment-changed">调课前的时间和教师未留存</span>
        </el-descriptions-item>
        <el-descriptions-item label="教室">{{ detail.classroom || '—' }}</el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag :type="statusOf(detail.status).type">{{ statusOf(detail.status).label }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="学生姓名">
          <span v-if="rosterLoading">加载中…</span>
          <span v-else-if="rosterFailed">名单加载失败</span>
          <span v-else-if="!enrolled.length">暂无学生</span>
          <div v-else class="student-tags">
            <el-tag v-for="student in enrolled" :key="student.id" type="info">{{ student.name }}</el-tag>
          </div>
        </el-descriptions-item>
        <el-descriptions-item label="请假人数">
          <span v-if="rosterLoading">加载中…</span>
          <span v-else-if="rosterFailed">—</span>
          <el-tag v-else :type="onLeave.length ? 'warning' : 'info'">{{ onLeave.length }} 人</el-tag>
        </el-descriptions-item>
        <el-descriptions-item v-if="onLeave.length" label="请假学生">
          <div class="student-tags">
            <el-tag v-for="student in onLeave" :key="student.id" type="warning">{{ student.name }}</el-tag>
          </div>
        </el-descriptions-item>
        <el-descriptions-item v-if="detail.operateType" label="最新变更">
          <el-tag :type="operationColors[detail.operateType] || 'info'">{{ operationLabels[detail.operateType] || detail.operateType }}</el-tag>
          <span class="operation-time">{{ detail.operateTime?.replace('T', ' ') }}</span>
          <template v-if="detail.operateType === 'LEAVE' && !rosterLoading && !rosterFailed">
            <div v-if="latestLeave.length">请假学生：{{ latestLeave.map(student => student.name).join('、') }}</div>
            <div v-else-if="detail.latestLeaveStudentIds === ''">已清空请假名单</div>
            <div v-else>历史记录未区分本次请假的学生，请核对请假名单。</div>
          </template>
          <div v-if="detail.operateReason">{{ detail.operateType === 'LEAVE' ? '事由：' : '' }}{{ detail.operateReason }}</div>
        </el-descriptions-item>
      </el-descriptions>
      <template #footer><el-button @click="detailVisible = false">返回列表</el-button></template>
    </el-dialog>

    <el-dialog v-model="recordVisible" title="本节上课记录" width="min(760px, 94vw)">
      <p v-if="recordPlan" class="context">{{ recordPlan.courseName }} · {{ recordPlan.planDate }}</p>
      <el-alert v-if="recordFailed" type="error" title="上课记录加载失败" :closable="false" />
      <el-table v-loading="recordLoading" :data="attendance" row-key="id" empty-text="暂无上课记录">
        <el-table-column prop="studentName" label="学生" min-width="110">
          <template #default="{ row }">{{ row.studentName || '—' }}</template>
        </el-table-column>
        <el-table-column label="实际开始" min-width="148">
          <template #default="{ row }">{{ row.actualStartTime?.replace('T', ' ') || '—' }}</template>
        </el-table-column>
        <el-table-column label="实际结束" min-width="148">
          <template #default="{ row }">{{ row.actualEndTime?.replace('T', ' ') || '—' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">{{ attendanceLabels[row.status] || '未知' }}</template>
        </el-table-column>
      </el-table>
      <AppPagination v-model:current-page="recordPageNum" :page-size="10"
                     :total="recordTotal" @current-change="loadRecords" />
      <template #footer><el-button @click="recordVisible = false">返回列表</el-button></template>
    </el-dialog>

    <el-dialog v-model="actionVisible" :title="actionLabels[action]" width="min(540px, 94vw)"
               :close-on-click-modal="!busy" :close-on-press-escape="!busy" :show-close="!busy">
      <p v-if="selected" class="context">{{ selected.courseName }} · {{ selected.planDate }} · {{ time(selected.startTime) }} – {{ time(selected.endTime) }}</p>
      <el-alert v-if="optionsFailed" type="error" title="选项加载失败，请关闭后重试。" :closable="false" />
      <el-form v-loading="optionsLoading" :model="form" label-width="90px" :disabled="busy" @submit.prevent="submitAction">
        <el-form-item v-if="action === 'LEAVE'" label="请假学生">
          <el-select v-model="form.studentIds" multiple filterable placeholder="选择本节课实际请假的学生" no-data-text="没有可登记的学生">
            <el-option v-for="student in students" :key="student.id" :label="student.name" :value="student.id" />
          </el-select>
          <div class="operation-time">保存后以当前勾选名单为准。</div>
        </el-form-item>
        <template v-if="action === 'RESCHEDULE'">
          <el-form-item label="上课日期" required><el-date-picker v-model="form.planDate" type="date" value-format="YYYY-MM-DD" /></el-form-item>
          <el-form-item label="开始时间" required><el-time-picker v-model="form.startTime" format="HH:mm" value-format="HH:mm" /></el-form-item>
          <el-form-item label="结束时间" required><el-time-picker v-model="form.endTime" format="HH:mm" value-format="HH:mm" /></el-form-item>
          <el-form-item label="授课教师" required>
            <el-select v-model="form.teacherId" filterable placeholder="选择本机构教师">
              <el-option v-for="teacher in teachers" :key="teacher.id" :label="teacher.name" :value="teacher.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="教室"><el-input v-model="form.classroom" maxlength="100" /></el-form-item>
        </template>
        <el-form-item label="原因" required><el-input v-model="form.reason" type="textarea" :rows="3" maxlength="200" show-word-limit /></el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="busy" @click="actionVisible = false">返回</el-button>
        <el-button :type="action === 'CANCEL' ? 'danger' : 'primary'" :loading="busy" :disabled="optionsLoading || optionsFailed" @click="submitAction">
          {{ action === 'CANCEL' ? '确认取消课程' : '确认保存' }}
        </el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped src="./Plan.css"></style>
