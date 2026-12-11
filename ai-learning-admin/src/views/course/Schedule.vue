<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import { reactive, ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { schedulePage, scheduleAdd, scheduleUpdate, scheduleDelete, type CourseSchedule } from '@/api/course'
import { studentPage } from '@/api/student'
import { teacherOptions as fetchTeacherOptions } from '@/api/teacher'
import { classPage } from '@/api/student'

const loading = ref(false)
const scheduleList = ref<CourseSchedule[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)

const viewMode = ref<'table' | 'calendar'>('table')

const searchForm = reactive({ studentName: '', teacherName: '', weekDay: null as number | null, status: null as number | null })

const studentOptions = ref<{ id: string; userName: string }[]>([])
const teacherOptions = ref<{ id: string; userName: string }[]>([])
const classOptions = ref<{ id: string; className: string }[]>([])

const weekDayOptions = [
  { value: 1, label: '周一' }, { value: 2, label: '周二' }, { value: 3, label: '周三' },
  { value: 4, label: '周四' }, { value: 5, label: '周五' }, { value: 6, label: '周六' }, { value: 7, label: '周日' }
]
const courseTypeOptions = ['一对一', '小班', '大班', '自习']
const timeSlots = ['07:00','07:30','08:00','08:30','09:00','09:30','10:00','13:00','13:30','14:00','14:30','15:00','15:30','16:00','16:30','17:00','18:00','18:30','19:00','19:30','20:00']

const dialogVisible = ref(false)
const dialogTitle = ref('新增排课')
const saving = ref(false)
const formData = reactive({
  id: null as string | null,
  studentId: '', studentName: '',
  teacherId: '', teacherName: '',
  classId: '', className: '',
  courseName: '', courseType: '一对一',
  weekDay: 1, startTime: '07:00', endTime: '09:30',
  hourlyRate: 0, classroom: '',
  startDate: '', endDate: '', status: 1
})

const fetchStudents = async () => {
  try {
    const res = await studentPage({ pageNum: 1, pageSize: 200, status: 1 })
    studentOptions.value = (res.data?.records || []).map((s: any) => ({ id: String(s.id), userName: s.userName }))
  } catch (e) { console.error('获取学生失败', e) }
}

const fetchTeachers = async () => {
  try {
    const res = await fetchTeacherOptions()
    teacherOptions.value = (res.data?.records || []).map((t: any) => ({ id: String(t.id), userName: t.userName }))
  } catch (e) { console.error('获取教师失败', e) }
}

const fetchClasses = async () => {
  try {
    const res = await classPage({ pageNum: 1, pageSize: 200, status: 1 })
    classOptions.value = (res.data?.records || []).map((c: any) => ({ id: String(c.id), className: c.className }))
  } catch (e) { console.error('获取班级失败', e) }
}

const fetchList = async () => {
  loading.value = true
  try {
    const res = await schedulePage({
      pageNum: pageNum.value, pageSize: pageSize.value,
      studentName: searchForm.studentName || undefined,
      teacherName: searchForm.teacherName || undefined,
      weekDay: searchForm.weekDay ?? undefined, status: searchForm.status ?? undefined
    })
    scheduleList.value = res.data?.records || []
    total.value = Number(res.data?.total) || 0
  } finally { loading.value = false }
}

const handleSearch = () => { pageNum.value = 1; fetchList() }
const handleReset = () => { Object.assign(searchForm, { studentName:'', teacherName:'', weekDay:null, status:null }); handleSearch() }

const handleAdd = () => {
  dialogTitle.value = '新增排课'
  Object.assign(formData, {
    id:null, studentId:'', studentName:'', teacherId:'', teacherName:'',
    classId:'', className:'', courseName:'', courseType:'一对一',
    weekDay:1, startTime:'07:00', endTime:'09:30', hourlyRate:0, classroom:'',
    startDate:'', endDate:'', status:1
  })
  dialogVisible.value = true
}

const handleEdit = (row: CourseSchedule) => {
  dialogTitle.value = '编辑排课'
  Object.assign(formData, {
    id: String(row.id || ''),
    studentId: String(row.studentId || ''),
    studentName: row.studentName || '',
    teacherId: String(row.teacherId || ''),
    teacherName: row.teacherName || '',
    classId: String(row.classId || ''),
    className: row.className || '',
    courseName: row.courseName || '',
    courseType: row.courseType || '一对一',
    weekDay: row.weekDay,
    startTime: row.startTime,
    endTime: row.endTime,
    hourlyRate: row.hourlyRate || 0,
    classroom: row.classroom || '',
    startDate: row.startDate || '',
    endDate: row.endDate || '',
    status: Number(row.status)
  })
  dialogVisible.value = true
}

const handleStudentChange = (val: string) => { formData.studentName = studentOptions.value.find(s => s.id === val)?.userName || '' }
const handleTeacherChange = (val: string) => { formData.teacherName = teacherOptions.value.find(t => t.id === val)?.userName || '' }
const handleClassChange = (val: string) => { formData.className = classOptions.value.find(c => c.id === val)?.className || '' }

const handleSubmit = async () => {
  if (!formData.studentId) { ElMessage.warning('请选择学生'); return }
  if (!formData.teacherId) { ElMessage.warning('请选择教师'); return }
  if (!formData.courseName) { ElMessage.warning('请输入课程名称'); return }
  saving.value = true
  try {
    // 直接传字符串，不做 Number() 转换
    const submitData = {
      ...formData,
      studentId: formData.studentId,
      teacherId: formData.teacherId,
      classId: formData.classId || null
    }
    if (formData.id) {
      await scheduleUpdate(Number(formData.id), submitData as any)
      ElMessage.success('修改成功')
    } else {
      await scheduleAdd(submitData as any)
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false; fetchList()
  } finally { saving.value = false }
}

const handleDelete = (row: CourseSchedule) => {
  ElMessageBox.confirm(`确定删除「${row.studentName}」的「${row.courseName}」？`, '确认', { type:'warning' })
      .then(async () => { await scheduleDelete(Number(row.id!)); ElMessage.success('删除成功'); fetchList() })
}

const getWeekDayLabel = (d: number | string) => weekDayOptions.find(w => w.value === Number(d))?.label || ''
const getStatusTag = (s: number | string) => Number(s) === 1 ? { text:'进行中', type:'success' as const } : { text:'已结束', type:'info' as const }

onMounted(() => { fetchStudents(); fetchTeachers(); fetchClasses(); fetchList() })
</script>

<template>
  <div class="schedule-container">
    <el-card class="search-card">
      <el-form :model="searchForm" inline>
        <el-form-item label="学生"><el-input v-model="searchForm.studentName" clearable style="width:120px" /></el-form-item>
        <el-form-item label="教师"><el-input v-model="searchForm.teacherName" clearable style="width:120px" /></el-form-item>
        <el-form-item label="星期">
          <el-select v-model="searchForm.weekDay" clearable style="width:90px">
            <el-option v-for="w in weekDayOptions" :key="w.value" :label="w.label" :value="w.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="searchForm.status" clearable style="width:90px">
            <el-option label="进行中" :value="1" /><el-option label="已结束" :value="0" />
          </el-select>
        </el-form-item>
        <el-form-item><el-button type="primary" @click="handleSearch">搜索</el-button><el-button @click="handleReset">重置</el-button></el-form-item>
      </el-form>
    </el-card>

    <el-card>
      <div class="table-header">
        <div>
          <span class="table-title">排课列表（共 {{ total }} 条）</span>
          <el-button-group style="margin-left:12px">
            <el-button :type="viewMode==='table'?'primary':'default'" size="small" @click="viewMode='table'">列表</el-button>
            <el-button :type="viewMode==='calendar'?'primary':'default'" size="small" @click="viewMode='calendar'">日历</el-button>
          </el-button-group>
        </div>
        <el-button type="primary" @click="handleAdd">新增排课</el-button>
      </div>

      <el-table v-if="viewMode==='table'" :data="scheduleList" v-loading="loading" border stripe>
        <el-table-column type="index" label="#" width="45" />
        <el-table-column prop="studentName" label="学生" min-width="100" />
        <el-table-column prop="teacherName" label="教师" width="70" />
        <el-table-column prop="courseName" label="课程" min-width="130" />
        <el-table-column prop="courseType" label="类型" width="60" />
        <el-table-column label="时间" width="180"><template #default="{row}">{{ getWeekDayLabel(row.weekDay) }} {{ row.startTime }}-{{ row.endTime }}</template></el-table-column>
        <el-table-column label="课时费" width="80"><template #default="{row}"><span style="color:#f56c6c">¥{{ row.hourlyRate }}</span></template></el-table-column>
        <el-table-column prop="classroom" label="教室" width="70" />
        <el-table-column label="状态" width="70"><template #default="{row}"><el-tag :type="getStatusTag(row.status).type" size="small">{{ getStatusTag(row.status).text }}</el-tag></template></el-table-column>
        <el-table-column label="有效期" width="180"><template #default="{row}">{{ row.startDate }} ~ {{ row.endDate }}</template></el-table-column>
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{row}"><el-button type="primary" size="small" link @click="handleEdit(row)">编辑</el-button><el-button type="danger" size="small" link @click="handleDelete(row)">删除</el-button></template>
        </el-table-column>
      </el-table>

      <div v-else class="calendar-view">
        <div v-for="day in weekDayOptions" :key="day.value" class="calendar-column">
          <div class="calendar-header">{{ day.label }}</div>
          <div class="calendar-body">
            <div v-for="s in scheduleList.filter(x=>Number(x.weekDay)===day.value)" :key="s.id" class="calendar-item" :class="{inactive:Number(s.status)===0}">
              <div class="item-time">{{ s.startTime }}-{{ s.endTime }}</div>
              <div class="item-name">{{ s.studentName }}</div>
              <div class="item-course">{{ s.courseName }}</div>
              <div class="item-room">{{ s.classroom }}</div>
            </div>
            <div v-if="!scheduleList.filter(x=>Number(x.weekDay)===day.value).length" class="empty-day">暂无</div>
          </div>
        </div>
      </div>

      <AppPagination v-if="viewMode==='table'" v-model:current-page="pageNum" v-model:page-size="pageSize" :total="total" :page-sizes="[10,20,50]" />
    </el-card>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="620px" :close-on-click-modal="false">
      <el-form :model="formData" label-width="90px">
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="学生" required><el-select v-model="formData.studentId" filterable style="width:100%" @change="handleStudentChange"><el-option v-for="s in studentOptions" :key="s.id" :label="s.userName" :value="s.id" /></el-select></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="教师" required><el-select v-model="formData.teacherId" filterable style="width:100%" @change="handleTeacherChange"><el-option v-for="t in teacherOptions" :key="t.id" :label="t.userName" :value="t.id" /></el-select></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="班级"><el-select v-model="formData.classId" filterable style="width:100%" @change="handleClassChange" clearable><el-option v-for="c in classOptions" :key="c.id" :label="c.className" :value="c.id" /></el-select></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="课程名称" required><el-input v-model="formData.courseName" /></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="课程类型"><el-select v-model="formData.courseType" style="width:100%"><el-option v-for="t in courseTypeOptions" :key="t" :label="t" :value="t" /></el-select></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="教室"><el-input v-model="formData.classroom" /></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="星期" required><el-select v-model="formData.weekDay" style="width:100%"><el-option v-for="w in weekDayOptions" :key="w.value" :label="w.label" :value="w.value" /></el-select></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="课时费"><el-input-number v-model="formData.hourlyRate" :min="0" :step="10" style="width:100%" /></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="开始时间" required><el-select v-model="formData.startTime" style="width:100%"><el-option v-for="t in timeSlots" :key="t" :label="t" :value="t" /></el-select></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="结束时间" required><el-select v-model="formData.endTime" style="width:100%"><el-option v-for="t in timeSlots" :key="t" :label="t" :value="t" /></el-select></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="开始日期"><el-date-picker v-model="formData.startDate" type="date" style="width:100%" value-format="YYYY-MM-DD" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="结束日期"><el-date-picker v-model="formData.endDate" type="date" style="width:100%" value-format="YYYY-MM-DD" /></el-form-item></el-col>
        </el-row>
        <el-form-item label="状态"><el-radio-group v-model="formData.status"><el-radio :value="1">进行中</el-radio><el-radio :value="0">已结束</el-radio></el-radio-group></el-form-item>
      </el-form>
      <template #footer><el-button @click="dialogVisible=false">取消</el-button><el-button type="primary" :loading="saving" @click="handleSubmit">确定</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.schedule-container { padding:20px; max-width:1400px; .search-card{margin-bottom:16px} .table-header{display:flex;justify-content:space-between;align-items:center;margin-bottom:16px;.table-title{font-size:16px;font-weight:600}} }
.calendar-view { display:flex; gap:8px; min-height:400px;
  .calendar-column { flex:1; border:1px solid #e6e6e6; border-radius:4px; overflow:hidden;
    .calendar-header { background:#409eff; color:#fff; text-align:center; padding:10px; font-weight:600; }
    .calendar-body { padding:8px;
      .calendar-item { background:#ecf5ff; border-radius:4px; padding:8px; margin-bottom:6px; font-size:12px;
        .item-time{color:#409eff;font-weight:600}.item-name{font-weight:600;margin-top:2px}.item-course{color:#666}.item-room{color:#999}
        &.inactive{opacity:0.5;background:#f5f5f5}
      }
      .empty-day{text-align:center;color:#ccc;padding:20px 0;font-size:12px}
    }
  }
}
</style>