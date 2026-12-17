<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import AssignHomeworkDialog from '@/views/exam/AssignHomeworkDialog.vue'
import { schoolGrades } from '@/utils/registration'
import { reactive, ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { classPage, classAdd, classUpdate, classDelete, classDetail } from '@/api/student'
import * as echarts from 'echarts'
import {teacherOptions as fetchTeacherOptions} from "@/api/teacher";

interface ClassInfo {
  id: number
  className: string
  classCode: string
  gradeCode: string
  classType: number
  headTeacherCode: number
  headTeacherName: string        // ← 班主任姓名
  assistantTeacherCode: number   // ← 助教ID
  assistantTeacherName: string   // ← 助教姓名
  maxStudentCount: number
  currentStudentCount: number
  studentPercent: number         // ← 满班率
  startDate: string
  endDate: string
  classroom: string
  status: number
  description: string
  createTime: string
}

const loading = ref(false)
const classList = ref<ClassInfo[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)

/** 布置作业：把当前行的班级传给弹层，发布成功后提示教师去「我的试卷」查看认领与提交。 */
const homeworkOpen = ref(false)
const homeworkTarget = ref<{ id: string; name: string; grade: string }>()
function assignHomework(row: ClassInfo) {
  homeworkTarget.value = { id: String(row.id), name: row.className, grade: row.gradeCode }
  homeworkOpen.value = true
}
function onHomeworkPublished() {
  ElMessage.success('作业已发布，学生可在「班级试卷与练习」里认领')
}

// ============ 搜索 ============
const searchForm = reactive({ className: '', gradeCode: '', status: null as number | null })

// ============ 年级选项 ============
const gradeOptions = schoolGrades.map(grade => ({ label: grade, value: grade }))

const classTypeOptions = [
  { label: '普通班', value: 1 }, { label: 'VIP班', value: 2 },
  { label: '一对一', value: 3 }, { label: '直播班', value: 4 }, { label: 'AI训练班', value: 5 }
]

// ============ 新增/编辑弹窗 ============
const dialogVisible = ref(false)
const dialogTitle = ref('新增班级')
const saving = ref(false)
const formData = reactive({
  id: null as number | null,
  className: '',
  classCode: '',
  gradeCode: '',
  classType: 1,
  maxStudentCount: 30,
  classroom: '',
  startDate: '',
  endDate: '',
  description: '',
  headTeacherCode: null as number | null,
  assistantTeacherCode: null as number | null,
  status: 1
})

// ============ 详情弹窗 ============
const detailVisible = ref(false)
const detailData = ref<ClassInfo | null>(null)

// ============ 图表 ============
const barRef = ref<HTMLElement | null>(null)

const fetchList = async () => {
  loading.value = true
  try {
    const res = await classPage({
      pageNum: pageNum.value, pageSize: pageSize.value,
      className: searchForm.className || undefined,
      gradeCode: searchForm.gradeCode || undefined,
      status: searchForm.status
    })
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
    xAxis: { type: 'category', data: classList.value.map(c => c.className) },
    yAxis: { type: 'value', name: '人数' },
    series: [
      { name: '当前人数', type: 'bar', data: classList.value.map(c => c.currentStudentCount), itemStyle: { color: '#409eff' }, barMaxWidth: 40 },
      { name: '上限', type: 'bar', data: classList.value.map(c => c.maxStudentCount), itemStyle: { color: '#e6a23c' }, barMaxWidth: 40 }
    ]
  })
}

const handleSearch = () => { pageNum.value = 1; fetchList() }
const handleReset = () => { Object.assign(searchForm, { className: '', gradeCode: '', status: null }); handleSearch() }

const handleAdd = () => {
  dialogTitle.value = '新增班级'
  Object.assign(formData, { id: null, className: '', classCode: '', gradeCode: '', classType: 1, maxStudentCount: 30, classroom: '', startDate: '', endDate: '', description: '', status: 1 })
  dialogVisible.value = true
}

const handleEdit = async (row: ClassInfo) => {
  dialogTitle.value = '编辑班级'
  try {
    const res = await classDetail(row.id)
    const d = res.data
    Object.assign(formData, {
      id: d.id,
      className: d.className,
      classCode: d.classCode,
      gradeCode: d.gradeCode,
      classType: Number(d.classType) || 1,        // ← 转数字
      headTeacherCode: d.headTeacherCode,
      assistantTeacherCode: d.assistantTeacherCode,
      maxStudentCount: Number(d.maxStudentCount) || 30,
      classroom: d.classroom || '',
      startDate: d.startDate || '',
      endDate: d.endDate || '',
      description: d.description || '',
      status: Number(d.status) || 1
    })
  } catch (e) { console.error('获取班级详情失败', e) }
  dialogVisible.value = true
}

const handleSubmit = async () => {
  if (!formData.className) { ElMessage.warning('请输入班级名称'); return }
  saving.value = true
  try {
    if (formData.id) {
      await classUpdate(formData.id, formData)
      ElMessage.success('修改成功')
    } else {
      await classAdd(formData)
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false
    fetchList()
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') } finally { saving.value = false }
}

const handleDelete = (row: ClassInfo) => {
  ElMessageBox.confirm(`确定删除班级「${row.className}」吗？`, '确认删除', { type: 'warning' })
      .then(async () => { await classDelete(row.id); ElMessage.success('删除成功'); fetchList() }).catch(() => {})
}

const handleDetail = async (row: ClassInfo) => {
  try {
    const res = await classDetail(row.id)
    detailData.value = res.data
    detailVisible.value = true
  } catch (e) { console.error(e) }
}

const getGradeLabel = (code: string) => gradeOptions.find(g => g.value === code)?.label || code
const getClassTypeLabel = (type: number | string) => {
  const map: Record<number, string> = {
    1: '普通班', 2: 'VIP班', 3: '一对一', 4: '直播班', 5: 'AI训练班'
  }
  return map[Number(type)] || '未知'
}

const getStatusTag = (s: number) => {
  if (s === 0) return { text: '已停用', type: 'danger' as const }
  if (s === 1) return { text: '正常', type: 'success' as const }
  if (s === 2) return { text: '已结课', type: 'info' as const }
  return { text: '未知', type: '' as const }
}
// ============ 教师列表（班主任/助教选择用） ============
const teacherOptions = ref<{ id: number; userName: string }[]>([])

const fetchTeachers = async () => {
  try {
    const res = await fetchTeacherOptions()
    teacherOptions.value = (res.data?.records || []).map((t: any) => ({
      id: t.id,
      userName: t.userName
    }))
  } catch (e) {
    console.error('获取教师列表失败', e)
    teacherOptions.value = []
  }
}

// 在 onMounted 中调用
onMounted(() => {
  fetchTeachers()
  fetchList()
})
</script>

<template>
  <div class="class-container">
    <!-- 图表 -->
    <el-card style="margin-bottom:16px" v-if="classList.length > 0">
      <template #header><span class="card-title">班级人数统计</span></template>
      <div ref="barRef" style="height:280px" />
    </el-card>

    <!-- 搜索 -->
    <el-card class="search-card">
      <el-form :model="searchForm" inline>
        <el-form-item label="班级名称"><el-input v-model="searchForm.className" placeholder="请输入" clearable style="width:180px" /></el-form-item>
        <el-form-item label="年级"><el-select v-model="searchForm.gradeCode" placeholder="全部" clearable style="width:120px"><el-option v-for="g in gradeOptions" :key="g.value" :label="g.label" :value="g.value" /></el-select></el-form-item>
        <el-form-item label="状态"><el-select v-model="searchForm.status" placeholder="全部" clearable style="width:100px"><el-option label="正常" :value="1" /><el-option label="已停用" :value="0" /><el-option label="已结课" :value="2" /></el-select></el-form-item>
        <el-form-item><el-button type="primary" @click="handleSearch">搜索</el-button><el-button @click="handleReset">重置</el-button></el-form-item>
      </el-form>
    </el-card>

    <!-- 表格 -->
    <el-card>
      <div class="table-header">
        <span class="table-title">班级列表（共 {{ total }} 个）</span>
        <el-button type="primary" @click="handleAdd">新增班级</el-button>
      </div>

      <el-table :data="classList" v-loading="loading" border stripe>
        <el-table-column type="index" label="序号" width="55" />
        <el-table-column prop="className" label="班级名称" min-width="160" />
        <el-table-column label="年级" width="80"><template #default="{row}">{{ getGradeLabel(row.gradeCode) }}</template></el-table-column>
        <el-table-column label="类型" width="100"><template #default="{row}">{{ getClassTypeLabel(row.classType) }}</template></el-table-column>
        <el-table-column prop="headTeacherName" label="班主任" width="90" />
        <el-table-column label="人数" width="100"><template #default="{row}">{{ row.currentStudentCount }} / {{ row.maxStudentCount }}</template></el-table-column>
        <el-table-column label="进度" width="120"><template #default="{row}"><el-progress :percentage="Math.round(row.currentStudentCount/row.maxStudentCount*100)" :stroke-width="8" /></template></el-table-column>
        <el-table-column prop="classroom" label="教室" width="100" />
        <el-table-column label="状态" width="80"><template #default="{row}"><el-tag :type="getStatusTag(row.status).type" size="small">{{ getStatusTag(row.status).text }}</el-tag></template></el-table-column>
        <el-table-column prop="createTime" label="创建时间" width="120" />
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{row}">
            <el-button type="primary" size="small" link @click="handleDetail(row)">详情</el-button>
            <el-button type="primary" size="small" link @click="handleEdit(row)">编辑</el-button>
            <el-button type="success" size="small" link @click="assignHomework(row)">布置作业</el-button>
            <el-button type="danger" size="small" link @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <AppPagination v-model:current-page="pageNum" v-model:page-size="pageSize" :total="total" :page-sizes="[10,20,50]" />
    </el-card>
    <AssignHomeworkDialog v-model="homeworkOpen" :class-id="homeworkTarget?.id ?? ''"
      :class-name="homeworkTarget?.name ?? ''" :grade="homeworkTarget?.grade ?? ''"
      @published="onHomeworkPublished" />

    <!-- 新增/编辑弹窗 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="600px" :close-on-click-modal="false">
      <el-form :model="formData" label-width="90px">
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="班级名称" required><el-input v-model="formData.className" placeholder="如：初三数学冲刺班" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="班级编码"><el-input v-model="formData.classCode" placeholder="自动生成或手动输入" /></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="年级" required>
              <el-select v-model="formData.gradeCode" placeholder="请选择" style="width:100%">
                <el-option v-for="g in gradeOptions" :key="g.value" :label="g.label" :value="g.value" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="班级类型">
              <el-select v-model="formData.classType" style="width:100%">
                <el-option v-for="t in classTypeOptions" :key="t.value" :label="t.label" :value="t.value" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="班主任">
              <el-select v-model="formData.headTeacherCode" placeholder="请选择" clearable style="width:100%">
                <el-option v-for="t in teacherOptions" :key="t.id" :label="t.userName" :value="t.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="助教">
              <el-select v-model="formData.assistantTeacherCode" placeholder="请选择" clearable style="width:100%">
                <el-option v-for="t in teacherOptions" :key="t.id" :label="t.userName" :value="t.id" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="最大人数"><el-input-number v-model="formData.maxStudentCount" :min="1" :step="1" style="width:100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="教室"><el-input v-model="formData.classroom" placeholder="如：301教室" /></el-form-item></el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="开班日期"><el-date-picker v-model="formData.startDate" type="date" placeholder="选择日期" style="width:100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="结课日期"><el-date-picker v-model="formData.endDate" type="date" placeholder="选择日期" style="width:100%" /></el-form-item></el-col>
        </el-row>
        <el-form-item label="班级介绍"><el-input v-model="formData.description" type="textarea" :rows="3" placeholder="选填" /></el-form-item>
        <el-form-item label="状态"><el-radio-group v-model="formData.status"><el-radio :value="1">正常</el-radio><el-radio :value="0">停用</el-radio><el-radio :value="2">结课</el-radio></el-radio-group></el-form-item>
      </el-form>
      <template #footer><el-button @click="dialogVisible=false">取消</el-button><el-button type="primary" :loading="saving" @click="handleSubmit">确定</el-button></template>
    </el-dialog>

    <!-- 详情弹窗 -->
    <el-dialog v-model="detailVisible" title="班级详情" width="550px">
      <el-descriptions v-if="detailData" :column="2" border>
        <el-descriptions-item label="班级名称">{{ detailData.className }}</el-descriptions-item>
        <el-descriptions-item label="编码">{{ detailData.classCode || '-' }}</el-descriptions-item>
        <el-descriptions-item label="年级">{{ getGradeLabel(detailData.gradeCode) }}</el-descriptions-item>
        <el-descriptions-item label="类型">{{ getClassTypeLabel(detailData.classType) }}</el-descriptions-item>
        <el-descriptions-item label="班主任">{{ detailData.headTeacherName || '-' }}</el-descriptions-item>
        <el-descriptions-item label="助教">{{ detailData.assistantTeacherName || '-' }}</el-descriptions-item>
        <el-descriptions-item label="人数">{{ detailData.currentStudentCount }} / {{ detailData.maxStudentCount }}</el-descriptions-item>
        <el-descriptions-item label="状态"><el-tag :type="getStatusTag(detailData.status).type" size="small">{{ getStatusTag(detailData.status).text }}</el-tag></el-descriptions-item>
        <el-descriptions-item label="教室">{{ detailData.classroom || '-' }}</el-descriptions-item>
        <el-descriptions-item label="开班日期">{{ detailData.startDate || '-' }}</el-descriptions-item>
        <el-descriptions-item label="结课日期">{{ detailData.endDate || '-' }}</el-descriptions-item>
        <el-descriptions-item label="班级介绍" :span="2">{{ detailData.description || '-' }}</el-descriptions-item>
        <el-descriptions-item label="创建时间">{{ detailData.createTime || '-' }}</el-descriptions-item>
      </el-descriptions>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.class-container { padding:20px; max-width:1400px; .search-card{margin-bottom:16px} .table-header{display:flex;justify-content:space-between;align-items:center;margin-bottom:16px;.table-title{font-size:16px;font-weight:600}} .card-title{font-size:16px;font-weight:600} }
</style>