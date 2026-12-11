
<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import { reactive, ref, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  recordPage, recordSign, recordAbsence, recordComplete, recordCancel,
  saveSummary, createFromSchedule
} from '@/api/classRecord'

const route = useRoute()
const classId = ref(Number(route.query.classId) || 0)
const className = ref(decodeURIComponent(route.query.className as string || ''))

const loading = ref(false)
const recordList = ref<any[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)
const searchForm = reactive({ status: null as number | null })

// ==================== 生成上课记录弹窗 ====================
const createVisible = ref(false)
const createForm = reactive({
  scheduleId: 0,
  courseDate: '',
  keyPoints: '',
  homeworkContent: '',
  homeworkImage: ''   // 作业图片URL，预留
})

// ==================== 课堂表现编辑弹窗 ====================
const performanceVisible = ref(false)
const performanceForm = reactive({ id: 0, studentName: '', performance: '' })

// ==================== 课程总结弹窗 ====================
const summaryVisible = ref(false)
const summaryForm = reactive({
  scheduleId: 0,
  classId: 0,
  courseDate: '',
  teachingSummary: '',
  homeworkAssigned: '',
  teacherRemark: ''
})

// 取消课程弹窗
const cancelVisible = ref(false)
const cancelForm = reactive({ id: 0, reason: '' })

// ============ 工具函数 ============
const getStatusTag = (s: number | string) => {
  switch (Number(s)) {
    case 0: return { text: '待上课', type: 'info' as const }
    case 1: return { text: '已签到', type: 'warning' as const }
    case 2: return { text: '已完成', type: 'success' as const }
    case 3: return { text: '已取消', type: 'danger' as const }
    case 4: return { text: '学生请假', type: 'danger' as const }
    case 5: return { text: '待调课或取消', type: 'danger' as const }
    case 6: return { text: '缺勤', type: 'danger' as const }
    default: return { text: '未知', type: '' as const }
  }
}

// ============ 数据获取 ============
const fetchList = async () => {
  loading.value = true
  try {
    const res = await recordPage({
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      classId: classId.value,
      status: searchForm.status
    })
    recordList.value = res.data?.records || []
    total.value = Number(res.data?.total) || 0
  } finally { loading.value = false }
}

const handleSearch = () => { pageNum.value = 1; fetchList() }
const handleReset = () => { searchForm.status = null; handleSearch() }

// ============ 分页事件 ============
const handlePageChange = (page: number) => { pageNum.value = page; fetchList() }
const handleSizeChange = (size: number) => { pageSize.value = size; pageNum.value = 1; fetchList() }

// ============ 签到 ============
const handleAbsence = async (id: string | number) => {
  try {
    await recordAbsence(id)
    await fetchList()
  } catch { /* The request handler displays the error. */ }
}

const handleSign = async (row: any) => {
  try {
    await recordSign(Number(row.id))
    ElMessage.success('已签到')
    fetchList()
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') }
}

// ============ 完成课程 ============
const handleComplete = async (row: any) => {
  try {
    await recordComplete(Number(row.id), {
      performance: row.performance || '良好',
      homeworkDone: row.homeworkDone ?? 1
    })
    ElMessage.success('已完成')
    fetchList()
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') }
}

// ============ 课堂表现 ============
const handlePerformance = (row: any) => {
  performanceForm.id = Number(row.id)
  performanceForm.studentName = row.studentName || ''
  performanceForm.performance = row.performance || ''
  performanceVisible.value = true
}

const submitPerformance = async () => {
  try {
    // 调用保存表现接口，假设 recordComplete 可以局部更新表现，或单独接口
    // 此处暂用 recordComplete 传递 performance
    await recordComplete(performanceForm.id, { performance: performanceForm.performance })
    ElMessage.success('表现已保存')
    performanceVisible.value = false
    fetchList()
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') }
}

// ============ 取消课程 ============
const handleCancelClick = (row: any) => {
  cancelForm.id = Number(row.id)
  cancelForm.reason = ''
  cancelVisible.value = true
}

const submitCancel = async () => {
  if (!cancelForm.reason) { ElMessage.warning('请输入取消原因'); return }
  try {
    await recordCancel(cancelForm.id, cancelForm.reason)
    ElMessage.success('已取消')
    cancelVisible.value = false
    fetchList()
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') }
}

// ============ 生成上课记录 ============
const handleCreateClick = () => {
  createForm.scheduleId = 0
  createForm.courseDate = ''
  createForm.keyPoints = ''
  createForm.homeworkContent = ''
  createForm.homeworkImage = ''
  createVisible.value = true
}

const submitCreate = async () => {
  if (!createForm.scheduleId) { ElMessage.warning('请输入排课计划ID'); return }
  if (!createForm.courseDate) { ElMessage.warning('请输入上课日期'); return }
  try {
    await createFromSchedule(createForm.scheduleId, createForm.courseDate, {
      keyPoints: createForm.keyPoints,
      homeworkContent: createForm.homeworkContent,
      homeworkImage: createForm.homeworkImage || undefined
    })
    ElMessage.success('上课记录已生成')
    createVisible.value = false
    fetchList()
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') }
}

// ============ 课程总结 ============
const handleSummaryClick = (row: any) => {
  Object.assign(summaryForm, {
    scheduleId: row.scheduleId,
    classId: row.classId,
    courseDate: row.courseDate,
    teachingSummary: '',
    homeworkAssigned: '',
    teacherRemark: ''
  })
  summaryVisible.value = true
}

const submitSummary = async () => {
  try {
    await saveSummary(summaryForm)
    ElMessage.success('课程总结已保存')
    summaryVisible.value = false
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') }
}

onMounted(() => { fetchList() })
</script>

<template>
  <div class="record-container">
    <div class="page-header">
      <h2>{{ className || '班级' }} · 上课记录</h2>
      <el-button type="primary" @click="handleCreateClick">生成上课记录</el-button>
    </div>

    <el-card class="search-card">
      <el-form :model="searchForm" inline>
        <el-form-item label="状态">
          <el-select v-model="searchForm.status" clearable style="width:130px">
            <el-option label="待上课" :value="0" />
            <el-option label="已签到" :value="1" />
            <el-option label="已完成" :value="2" />
            <el-option label="已取消" :value="3" />
            <el-option label="学生请假" :value="4" />
            <el-option label="缺勤" :value="6" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleSearch">搜索</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card>
      <el-table :data="recordList" v-loading="loading" border stripe>
        <el-table-column type="index" label="#" width="40" />
        <el-table-column prop="studentName" label="学生" min-width="100" />
        <el-table-column prop="courseDate" label="日期" width="110" />
        <el-table-column label="时间" width="120">
          <template #default="{row}">{{ row.startTime }}-{{ row.endTime }}</template>
        </el-table-column>
        <el-table-column prop="teacherName" label="教师" width="80" />
        <el-table-column prop="performance" label="表现" width="100">
          <template #default="{row}">
            <span v-if="row.performance">{{ row.performance }}</span>
            <el-button v-else type="primary" link size="small" @click="handlePerformance(row)">填写</el-button>
          </template>
        </el-table-column>
        <el-table-column label="作业" width="70">
          <template #default="{row}">
            {{ Number(row.homeworkDone) === 1 ? '已完成' : '未完成' }}
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{row}">
            <el-tag :type="getStatusTag(row.status).type" size="small">
              {{ getStatusTag(row.status).text }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="原因" width="110">
          <template #default="{row}">
            {{ row.operateReason || row.cancelReason || '-' }}
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{row}">
            <el-button v-if="Number(row.status) === 0" type="primary" size="small" link @click="handleSign(row)">
              签到
            </el-button>
            <el-button v-if="Number(row.status) === 1" type="success" size="small" link @click="handleComplete(row)">
              完成
            </el-button>
            <el-button v-if="Number(row.status) === 1 && row.studentId" type="warning" size="small" link
                       @click="handleAbsence(row.id)">登记缺勤</el-button>
            <el-button v-if="[0,1].includes(Number(row.status))" type="warning" size="small" link @click="handlePerformance(row)">
              表现
            </el-button>
            <el-button v-if="[0,1].includes(Number(row.status))" type="danger" size="small" link @click="handleCancelClick(row)">
              取消
            </el-button>
            <el-button v-if="Number(row.status) === 1" type="info" size="small" link @click="handleSummaryClick(row)">
              总结
            </el-button>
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

    <!-- 生成上课记录弹窗 -->
    <el-dialog v-model="createVisible" title="生成上课记录" width="500px" :close-on-click-modal="false">
      <el-form :model="createForm" label-width="90px">
        <el-form-item label="排课计划ID" required>
          <el-input-number v-model="createForm.scheduleId" :min="1" style="width:100%" />
        </el-form-item>
        <el-form-item label="上课日期" required>
          <el-date-picker v-model="createForm.courseDate" type="date" style="width:100%" value-format="YYYY-MM-DD" />
        </el-form-item>
        <el-form-item label="知识点">
          <el-input v-model="createForm.keyPoints" type="textarea" :rows="2" placeholder="本次课程知识点" />
        </el-form-item>
        <el-form-item label="作业内容">
          <el-input v-model="createForm.homeworkContent" type="textarea" :rows="2" placeholder="布置的作业，留空则不发布" />
        </el-form-item>
        <el-form-item label="作业图片">
          <el-input v-model="createForm.homeworkImage" placeholder="图片链接（预留）" />
          <div style="color:#999;font-size:12px">支持输入图片URL，后续可扩展上传</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" @click="submitCreate">生成记录</el-button>
      </template>
    </el-dialog>

    <!-- 课堂表现弹窗 -->
    <el-dialog v-model="performanceVisible" title="课堂表现" width="400px">
      <el-form :model="performanceForm" label-width="80px">
        <el-form-item label="学生">
          <el-input v-model="performanceForm.studentName" disabled />
        </el-form-item>
        <el-form-item label="表现">
          <el-input v-model="performanceForm.performance" type="textarea" :rows="3" placeholder="输入课堂表现" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="performanceVisible = false">取消</el-button>
        <el-button type="primary" @click="submitPerformance">保存</el-button>
      </template>
    </el-dialog>

    <!-- 取消课程弹窗 -->
    <el-dialog v-model="cancelVisible" title="取消课程" width="450px">
      <el-form :model="cancelForm" label-width="80px">
        <el-form-item label="取消原因" required>
          <el-input v-model="cancelForm.reason" type="textarea" :rows="3" placeholder="请输入取消原因" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cancelVisible = false">取消</el-button>
        <el-button type="danger" @click="submitCancel" :disabled="!cancelForm.reason">确定取消</el-button>
      </template>
    </el-dialog>

    <!-- 课程总结弹窗 -->
    <el-dialog v-model="summaryVisible" title="课程总结" width="550px">
      <el-form :model="summaryForm" label-width="80px">
        <el-form-item label="教学内容">
          <el-input v-model="summaryForm.teachingSummary" type="textarea" :rows="4" placeholder="本次教学内容" />
        </el-form-item>
        <el-form-item label="课后作业">
          <el-input v-model="summaryForm.homeworkAssigned" type="textarea" :rows="3" placeholder="布置的作业" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="summaryForm.teacherRemark" type="textarea" :rows="2" placeholder="其他备注" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="summaryVisible = false">取消</el-button>
        <el-button type="primary" @click="submitSummary">保存总结</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.record-container {
  padding: 20px;
  max-width: 1300px;

  .page-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 16px;

    h2 {
      margin: 0;
    }
  }

  .search-card {
    margin-bottom: 16px;
  }
}
</style>