<template>
  <div class="record-container">
    <el-card>
      <template #header>上传记录</template>
      <el-table
          :data="recordList"
          v-loading="loading"
          border
          stripe
          style="width: 100%"
          :header-cell-style="{ background: '#f5f7fa', color: '#606266' }"
      >
        <el-table-column
            prop="title"
            label="练习标题"
            min-width="200"
        />
        <el-table-column
            prop="subject"
            label="学科"
            width="100"
            :formatter="formatSubject"
        />
        <el-table-column label="试卷图片数" width="100">
          <template #default="{ row }">
            {{ row.paperFilePaths ? row.paperFilePaths.split(';').length : 0 }}
          </template>
        </el-table-column>
        <el-table-column label="答题卡图片数" width="120">
          <template #default="{ row }">
            {{ row.answerFilePaths ? row.answerFilePaths.split(';').length : 0 }}
          </template>
        </el-table-column>
        <el-table-column prop="status" label="批改状态" width="100">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)">
              {{ statusText(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="上传时间" width="160" />
        <el-table-column label="操作" width="280" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="viewResult(row.id)">查看结果</el-button>
            <el-button v-if="Number(row.status) === 1" link type="danger" @click="stopGrading(row)">停止批改</el-button>
          </template>
        </el-table-column>
      </el-table>
      <AppPagination
          v-model:current-page="pageParams.pageNum"
          v-model:page-size="pageParams.pageSize"
          :total="total"
          :page-sizes="[10, 20, 50, 100]"
          @size-change="fetchRecords"
          @current-change="fetchRecords"
      />
    </el-card>
  </div>
</template>

<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import { ref, reactive, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { getPracticeRecords, cancelPractice } from '@/api/practice'
import { useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'

const router = useRouter()
const loading = ref(false)
const recordList = ref<any[]>([])
const total = ref(0)
const pageParams = reactive({
  pageNum: 1,
  pageSize: 10
})

const statusMap: Record<number, { text: string; type: string }> = {
  0: { text: '待处理', type: 'info' },
  1: { text: '处理中', type: 'warning' },
  2: { text: '已完成', type: 'success' },
  3: { text: '失败', type: 'danger' }
}

const statusText = (status: number) => statusMap[status]?.text || '未知'
const statusType = (status: number) => statusMap[status]?.type || 'info'

const formatSubject = (row: any) => {
  const map: Record<string, string> = {
    math: '数学', chinese: '语文', english: '英语',
    physics: '物理', chemistry: '化学', biology: '生物'
  }
  return map[row.subject] || row.subject
}

const fetchRecords = async () => {
  loading.value = true
  try {
    const res = await getPracticeRecords(pageParams.pageNum, pageParams.pageSize)
    recordList.value = res.data.records || []
    total.value = res.data.total || 0
  } catch (error) {
    console.error(error)
    ElMessage.error('获取记录失败')
  } finally {
    loading.value = false
  }
}

const viewResult = (id: number) => {
  router.push(`/practice/result/${id}`)
}

const stopGrading = async (row: any) => {
  try {
    await ElMessageBox.confirm(`确定停止这份练习的批改吗？停止后可重新发起。`, '停止批改', {
      type: 'warning', confirmButtonText: '停止', cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await cancelPractice(row.id)
    ElMessage.success('已停止批改')
    fetchRecords()
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.msg || '停止失败')
  }
}

onMounted(() => {
  fetchRecords()
})
</script>

<style scoped>
.record-container {
  padding: 20px;
}
</style>