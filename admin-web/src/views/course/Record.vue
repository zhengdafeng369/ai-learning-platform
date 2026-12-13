```vue
<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import { reactive, ref, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  recordPage,
  recordAdd,
  recordUpdate,
  recordDelete,
  recordDetail,
  recordStats    // 假设有统计接口，如无则移除
} from '@/api/classRecord'

// ============ 路由参数 ============
const route = useRoute()
const queryClassId = ref(Number(route.query.classId) || 0)
const queryClassName = ref(decodeURIComponent(route.query.className as string || ''))

// ============ 类型定义 ============
interface LessonRecord {
  id: number
  studentName: string
  teacherName: string
  courseName: string
  courseDate: string
  startTime: string
  endTime: string
  duration: number
  content: string
  performance: string
  homework: string
  homeworkDone: number
  remark: string
}

// ============ 列表数据 ============
const loading = ref(false)
const recordList = ref<LessonRecord[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)

// ============ 统计 ============
const stats = reactive({
  totalHours: 0,
  doneCount: 0,
  completionRate: 0
})

// ============ 搜索条件 ============
const searchForm = reactive({
  studentName: '',
  teacherName: '',
  dateRange: [] as string[],
  performance: ''
})

const performanceOptions = ['优秀', '良好', '一般', '需加强']
const timeSlots = [
  '08:00','08:30','09:00','09:30','10:00','10:30','11:00',
  '13:00','13:30','14:00','14:30','15:00','15:30','16:00','16:30','17:00',
  '18:00','18:30','19:00','19:30','20:00'
]

// ============ 新增/编辑弹窗 ============
const dialogVisible = ref(false)
const dialogTitle = ref('添加上课记录')
const saving = ref(false)
const formData = reactive({
  id: null as number | null,
  studentName: '',
  teacherName: '',
  courseName: '',
  courseDate: '',
  startTime: '08:00',
  endTime: '09:30',
  duration: 1.5,
  content: '',
  performance: '良好',
  homework: '',
  homeworkDone: 0,
  remark: ''
})

// ============ 详情弹窗 ============
const detailVisible = ref(false)
const detailData = ref<LessonRecord | null>(null)

// ============ 工具函数 ============
const getPerformanceTag = (p: string) => {
  switch (p) {
    case '优秀': return 'success'
    case '良好': return ''
    case '一般': return 'warning'
    case '需加强': return 'danger'
    default: return 'info'
  }
}

// ============ 数据获取 ============
const fetchList = async () => {
  loading.value = true
  try {
    const params: any = {
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      studentName: searchForm.studentName || undefined,
      teacherName: searchForm.teacherName || undefined,
      performance: searchForm.performance || undefined,
      classId: queryClassId.value || undefined
    }
    if (searchForm.dateRange && searchForm.dateRange.length === 2) {
      params.startDate = searchForm.dateRange[0]
      params.endDate = searchForm.dateRange[1]
    }

    const res = await recordPage(params)
    recordList.value = res.data?.records || []
    total.value = Number(res.data?.total) || 0

    // 如果后端在 page 接口中返回了汇总统计，可直接赋值
    // stats.totalHours = res.data?.totalHours || 0
    // stats.doneCount = res.data?.doneCount || 0
  } catch (e: any) {
    ElMessage.error(e?.message || '查询失败')
  } finally {
    loading.value = false
  }
}

// 获取统计数据（假设后端有独立接口，如无请注释并改用前端计算）
const fetchStats = async () => {
  try {
    // 如果后端实现了 recordStats 接口，参数类似 page 但无分页
    // const res = await recordStats({ classId: queryClassId.value })
    // stats.totalHours = res.data?.totalHours || 0
    // stats.doneCount = res.data?.doneCount || 0
    // stats.completionRate = stats.totalHours > 0 ? (stats.doneCount / stats.totalHours * 100).toFixed(0) : 0

    // 临时方案：使用当前页数据简单计算（不准确，仅演示）
    stats.totalHours = recordList.value.reduce((s, r) => s + (r.duration || 0), 0)
    stats.doneCount = recordList.value.filter(r => r.homeworkDone === 1).length
    stats.completionRate = total.value > 0 ? Number((stats.doneCount / total.value * 100).toFixed(0)) : 0
  } catch (e) {
    console.error('获取统计失败', e)
  }
}

// ============ 分页 ============
const handlePageChange = (page: number) => {
  pageNum.value = page
  fetchList()
}

const handleSizeChange = (size: number) => {
  pageSize.value = size
  pageNum.value = 1
  fetchList()
}

// ============ 搜索与重置 ============
const handleSearch = () => {
  pageNum.value = 1
  fetchList()
}
const handleReset = () => {
  Object.assign(searchForm, { studentName: '', teacherName: '', dateRange: [], performance: '' })
  handleSearch()
}

// ============ 新增/编辑 ============
const handleAdd = () => {
  dialogTitle.value = '添加上课记录'
  Object.assign(formData, {
    id: null,
    studentName: '',
    teacherName: '',
    courseName: '',
    courseDate: '',
    startTime: '08:00',
    endTime: '09:30',
    duration: 1.5,
    content: '',
    performance: '良好',
    homework: '',
    homeworkDone: 0,
    remark: ''
  })
  dialogVisible.value = true
}

const handleEdit = async (row: LessonRecord) => {
  dialogTitle.value = '编辑上课记录'
  try {
    const res = await recordDetail(row.id)
    const d = res.data
    Object.assign(formData, {
      id: d.id,
      studentName: d.studentName,
      teacherName: d.teacherName,
      courseName: d.courseName,
      courseDate: d.courseDate,
      startTime: d.startTime,
      endTime: d.endTime,
      duration: d.duration,
      content: d.content,
      performance: d.performance,
      homework: d.homework,
      homeworkDone: d.homeworkDone,
      remark: d.remark
    })
  } catch (e) {
    // 降级：直接使用行数据
    Object.assign(formData, row)
  }
  dialogVisible.value = true
}

const handleSubmit = async () => {
  if (!formData.studentName) { ElMessage.warning('请输入学生姓名'); return }
  if (!formData.courseName) { ElMessage.warning('请输入课程名称'); return }
  if (!formData.courseDate) { ElMessage.warning('请选择上课日期'); return }

  saving.value = true
  try {
    const submitData = {
      ...formData,
      duration: Number(formData.duration) || 1.5
    }
    if (formData.id) {
      await recordUpdate(submitData)
      ElMessage.success('修改成功')
    } else {
      await recordAdd(submitData)
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false
    fetchList()
  } catch (e: any) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    saving.value = false
  }
}

// ============ 删除 ============
const handleDelete = (row: LessonRecord) => {
  ElMessageBox.confirm(
      `确定删除「${row.studentName}」在${row.courseDate}的上课记录？`,
      '确认删除',
      { type: 'warning' }
  )
      .then(async () => {
        await recordDelete(row.id)
        ElMessage.success('删除成功')
        fetchList()
      })
      .catch(() => {})
}

// ============ 查看详情 ============
const handleDetail = async (row: LessonRecord) => {
  try {
    const res = await recordDetail(row.id)
    detailData.value = res.data
  } catch (e) {
    detailData.value = row
  }
  detailVisible.value = true
}

// ============ 初始化 ============
onMounted(() => {
  fetchList().then(() => fetchStats())
})
</script>

<template>
  <div class="record-container">
    <!-- 页面标题 -->
    <div class="page-header" v-if="queryClassName">
      <h2>{{ queryClassName }} · 上课记录</h2>
    </div>

    <!-- 统计卡片 -->
    <el-row :gutter="16" class="stat-row">
      <el-col :span="6">
        <el-card shadow="hover">
          <div class="stat-item">
            <div class="stat-value">{{ total }}</div>
            <div class="stat-label">总课时数</div>
          </div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <div class="stat-item">
            <div class="stat-value">{{ stats.totalHours }}h</div>
            <div class="stat-label">总时长(当前页)</div>
          </div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <div class="stat-item">
            <div class="stat-value">{{ stats.doneCount }}</div>
            <div class="stat-label">已交作业(当前页)</div>
          </div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <div class="stat-item">
            <div class="stat-value">{{ stats.completionRate }}%</div>
            <div class="stat-label">作业完成率(当前页)</div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 搜索区 -->
    <el-card class="search-card">
      <el-form :model="searchForm" inline>
        <el-form-item label="学生">
          <el-input v-model="searchForm.studentName" placeholder="请输入" clearable style="width:130px" />
        </el-form-item>
        <el-form-item label="教师">
          <el-input v-model="searchForm.teacherName" placeholder="请输入" clearable style="width:130px" />
        </el-form-item>
        <el-form-item label="日期">
          <el-date-picker
              v-model="searchForm.dateRange"
              type="daterange"
              range-separator="至"
              start-placeholder="开始"
              end-placeholder="结束"
              value-format="YYYY-MM-DD"
          />
        </el-form-item>
        <el-form-item label="表现">
          <el-select v-model="searchForm.performance" placeholder="全部" clearable style="width:100px">
            <el-option v-for="p in performanceOptions" :key="p" :label="p" :value="p" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleSearch">搜索</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- 表格 -->
    <el-card>
      <div class="table-header">
        <span class="table-title">上课记录</span>
        <el-button type="primary" @click="handleAdd">添加记录</el-button>
      </div>

      <el-table :data="recordList" v-loading="loading" border stripe>
        <el-table-column prop="studentName" label="学生" min-width="100" />
        <el-table-column prop="teacherName" label="教师" width="80" />
        <el-table-column prop="courseName" label="课程" min-width="140" />
        <el-table-column label="日期" width="140">
          <template #default="{row}">
            {{ row.courseDate }} {{ row.startTime }}-{{ row.endTime }}
          </template>
        </el-table-column>
        <el-table-column prop="duration" label="时长(h)" width="80" />
        <el-table-column label="表现" width="80">
          <template #default="{row}">
            <el-tag :type="getPerformanceTag(row.performance)" size="small">
              {{ row.performance }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="作业" width="80">
          <template #default="{row}">
            <el-tag :type="row.homeworkDone ? 'success' : 'info'" size="small">
              {{ row.homeworkDone ? '已完成' : '未完成' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" size="small" link @click="handleDetail(row)">详情</el-button>
            <el-button type="primary" size="small" link @click="handleEdit(row)">编辑</el-button>
            <el-button type="danger" size="small" link @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <AppPagination
          v-model:current-page="pageNum"
          v-model:page-size="pageSize"
          :total="total"
          :page-sizes="[10, 20, 50]"
          @current-change="handlePageChange"
          @size-change="handleSizeChange"
      />
    </el-card>

    <!-- 详情弹窗 -->
    <el-dialog v-model="detailVisible" title="上课详情" width="500px">
      <el-descriptions v-if="detailData" :column="1" border>
        <el-descriptions-item label="学生">{{ detailData.studentName }}</el-descriptions-item>
        <el-descriptions-item label="教师">{{ detailData.teacherName }}</el-descriptions-item>
        <el-descriptions-item label="课程">{{ detailData.courseName }}</el-descriptions-item>
        <el-descriptions-item label="日期">{{ detailData.courseDate }} {{ detailData.startTime }}-{{ detailData.endTime }}</el-descriptions-item>
        <el-descriptions-item label="教学内容">{{ detailData.content }}</el-descriptions-item>
        <el-descriptions-item label="课堂表现">
          <el-tag :type="getPerformanceTag(detailData.performance)" size="small">{{ detailData.performance }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="课后作业">{{ detailData.homework }}</el-descriptions-item>
        <el-descriptions-item label="作业完成">{{ detailData.homeworkDone ? '已完成' : '未完成' }}</el-descriptions-item>
        <el-descriptions-item label="备注">{{ detailData.remark || '-' }}</el-descriptions-item>
      </el-descriptions>
    </el-dialog>

    <!-- 新增/编辑弹窗 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="550px" :close-on-click-modal="false">
      <el-form :model="formData" label-width="80px">
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="学生" required>
              <el-input v-model="formData.studentName" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="教师" required>
              <el-input v-model="formData.teacherName" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="课程名称" required>
          <el-input v-model="formData.courseName" />
        </el-form-item>
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="上课日期" required>
              <el-date-picker v-model="formData.courseDate" type="date" style="width:100%" value-format="YYYY-MM-DD" />
            </el-form-item>
          </el-col>
          <el-col :span="6">
            <el-form-item label="开始">
              <el-select v-model="formData.startTime">
                <el-option v-for="t in timeSlots" :key="t" :label="t" :value="t" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="6">
            <el-form-item label="结束">
              <el-select v-model="formData.endTime">
                <el-option v-for="t in timeSlots" :key="t" :label="t" :value="t" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="教学内容">
          <el-input v-model="formData.content" type="textarea" :rows="3" />
        </el-form-item>
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="课堂表现">
              <el-select v-model="formData.performance" style="width:100%">
                <el-option v-for="p in performanceOptions" :key="p" :label="p" :value="p" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="作业完成">
              <el-switch v-model="formData.homeworkDone" :active-value="1" :inactive-value="0" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="课后作业">
          <el-input v-model="formData.homework" type="textarea" :rows="2" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="formData.remark" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSubmit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss" src="./Record.scss"></style>
```