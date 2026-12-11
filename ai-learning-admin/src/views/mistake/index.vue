<script setup lang="ts">
import AppPagination from '@/components/AppPagination.vue'
import { reactive, ref, onMounted, computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { mistakePage, mistakeStats, mistakeReview, mistakeTodayTasks, mistakeDelete, type MistakeItem, type MistakeStats } from '@/api/mistake'

// ============ 视图模式 ============
const activeTab = ref<'all' | 'today'>('all')

// ============ 统计 ============
const stats = ref<MistakeStats>({
  notMasteredCount: 0, fuzzyCount: 0, masteredCount: 0, totalCount: 0, todayReviewCount: 0, correctRate: 0
})

// ============ 列表 ============
const loading = ref(false)
const mistakeList = ref<MistakeItem[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)

// ============ 今日任务 ============
const todayTasks = ref<MistakeItem[]>([])
const todayLoading = ref(false)

// ============ 搜索 ============
const searchForm = reactive({
  masteryLevel: '',
  errorType: '',
  knowledgePoint: ''
})

// ============ 详情弹窗 ============
const detailVisible = ref(false)
const detailData = ref<MistakeItem | null>(null)
const showAnswer = ref(false)

// ============ 统计 ============
const fetchStats = async () => {
  try {
    const res = await mistakeStats()
    stats.value = res.data
  } catch (e) { console.error('获取统计失败', e) }
}

// ============ 查询列表 ============
const fetchList = async () => {
  loading.value = true
  try {
    const res = await mistakePage({
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      masteryLevel: searchForm.masteryLevel || undefined,
      errorType: searchForm.errorType || undefined,
      knowledgePoint: searchForm.knowledgePoint || undefined
    })
    mistakeList.value = res.data?.records || []
    total.value = res.data?.total || 0
  } catch (e) { console.error('查询失败', e) } finally { loading.value = false }
}

const handleSearch = () => { pageNum.value = 1; fetchList() }
const handleReset = () => { Object.assign(searchForm, { masteryLevel: '', errorType: '', knowledgePoint: '' }); handleSearch() }

// ============ 今日任务 ============
const fetchTodayTasks = async () => {
  todayLoading.value = true
  try {
    const res = await mistakeTodayTasks()
    todayTasks.value = res.data || []
  } catch (e) { console.error('获取今日任务失败', e) } finally { todayLoading.value = false }
}

// ============ 复习 ============
const reviewingId = ref<number | null>(null)
const handleReview = async (item: MistakeItem, isCorrect: boolean) => {
  reviewingId.value = item.id
  try {
    const res = await mistakeReview(item.questionId, isCorrect)
    const newLevel = res.data?.newLevel
    ElMessage.success(isCorrect ? '已掌握，继续加油！' : '标记为未掌握，继续练习')

    // 更新列表中的状态
    if (activeTab.value === 'today') {
      fetchTodayTasks()
    } else {
      fetchList()
    }
    fetchStats()
  } catch (e) { console.error('操作失败', e) } finally { reviewingId.value = null }
}

// ============ 查看详情 ============
const handleDetail = (item: MistakeItem) => {
  detailData.value = item
  showAnswer.value = false
  detailVisible.value = true
}

// ============ 删除 ============
const handleDelete = (item: MistakeItem) => {
  ElMessageBox.confirm('确定删除这道错题吗？', '确认删除', { type: 'warning' })
      .then(async () => {
        await mistakeDelete(item.id)
        ElMessage.success('删除成功')
        fetchList()
        fetchStats()
      }).catch(() => {})
}

// ============ 切换Tab ============
const handleTabChange = (tab: 'all' | 'today') => {
  activeTab.value = tab
  if (tab === 'today') {
    fetchTodayTasks()
  } else {
    fetchList()
  }
}

// ============ 工具 ============
const getLevelLabel = (level: string) => {
  switch (level) {
    case 'NOT_MASTERED': return '未掌握'
    case 'FUZZY': return '模糊'
    case 'MASTERED': return '已掌握'
    default: return level
  }
}

const getLevelTag = (level: string) => {
  switch (level) {
    case 'NOT_MASTERED': return 'danger'
    case 'FUZZY': return 'warning'
    case 'MASTERED': return 'success'
    default: return 'info'
  }
}

const getLevelDot = (level: string) => {
  switch (level) {
    case 'NOT_MASTERED': return '#f56c6c'
    case 'FUZZY': return '#e6a23c'
    case 'MASTERED': return '#67c23a'
    default: return '#909399'
  }
}

const getErrorTypeLabel = (type: string) => {
  const map: Record<string, string> = {
    '1': '知识点错误', '2': '粗心', '3': '审题不清', '4': '时间不足', '5': '其他',
    '概念混淆': '概念混淆', '计算失误': '计算失误', '审题不清': '审题不清', '解题策略不当': '解题策略不当', '知识点缺失': '知识点缺失'
  }
  return map[type] || type
}

// 未完成今日任务数
const undoneCount = computed(() => todayTasks.value.length)

onMounted(() => {
  fetchStats()
  fetchList()
})
</script>

<template>
  <div class="mistake-container">
    <!-- 统计卡片 -->
    <el-row :gutter="16" class="stat-row">
      <el-col :span="4">
        <el-card shadow="hover" class="stat-card danger" @click="searchForm.masteryLevel='NOT_MASTERED';handleSearch()">
          <div class="stat-value">{{ stats.notMasteredCount }}</div>
          <div class="stat-label">未掌握</div>
        </el-card>
      </el-col>
      <el-col :span="4">
        <el-card shadow="hover" class="stat-card warning" @click="searchForm.masteryLevel='FUZZY';handleSearch()">
          <div class="stat-value">{{ stats.fuzzyCount }}</div>
          <div class="stat-label">模糊</div>
        </el-card>
      </el-col>
      <el-col :span="4">
        <el-card shadow="hover" class="stat-card success" @click="searchForm.masteryLevel='MASTERED';handleSearch()">
          <div class="stat-value">{{ stats.masteredCount }}</div>
          <div class="stat-label">已掌握</div>
        </el-card>
      </el-col>
      <el-col :span="4">
        <el-card shadow="hover" class="stat-card primary">
          <div class="stat-value">{{ stats.totalCount }}</div>
          <div class="stat-label">总计</div>
        </el-card>
      </el-col>
      <el-col :span="4">
        <el-card shadow="hover" class="stat-card today">
          <div class="stat-value">{{ stats.todayReviewCount }}</div>
          <div class="stat-label">今日待复习</div>
        </el-card>
      </el-col>
      <el-col :span="4">
        <el-card shadow="hover" class="stat-card rate">
          <div class="stat-value">{{ (stats.correctRate * 100).toFixed(0) }}%</div>
          <div class="stat-label">正确率</div>
        </el-card>
      </el-col>
    </el-row>

    <!-- Tab切换 -->
    <el-tabs v-model="activeTab" @tab-change="handleTabChange" class="mistake-tabs">
      <el-tab-pane label="全部错题" name="all" />
      <el-tab-pane name="today">
        <template #label>
          <span>今日复习</span>
          <el-badge :value="undoneCount" :max="99" class="badge" v-if="undoneCount > 0" />
        </template>
      </el-tab-pane>
    </el-tabs>

    <!-- 全部错题 -->
    <template v-if="activeTab === 'all'">
      <el-card class="search-card">
        <el-form :model="searchForm" inline>
          <el-form-item label="掌握程度">
            <el-select v-model="searchForm.masteryLevel" placeholder="全部" clearable style="width:120px">
              <el-option label="未掌握" value="NOT_MASTERED" />
              <el-option label="模糊" value="FUZZY" />
              <el-option label="已掌握" value="MASTERED" />
            </el-select>
          </el-form-item>
          <el-form-item label="错误类型">
            <el-select v-model="searchForm.errorType" placeholder="全部" clearable style="width:120px">
              <el-option label="知识点错误" value="1" />
              <el-option label="粗心" value="2" />
              <el-option label="审题不清" value="3" />
              <el-option label="时间不足" value="4" />
            </el-select>
          </el-form-item>
          <el-form-item label="知识点"><el-input v-model="searchForm.knowledgePoint" placeholder="搜索知识点" clearable style="width:160px" /></el-form-item>
          <el-form-item><el-button type="primary" @click="handleSearch">搜索</el-button><el-button @click="handleReset">重置</el-button></el-form-item>
        </el-form>
      </el-card>

      <el-card>
        <el-table :data="mistakeList" v-loading="loading" border stripe>
          <el-table-column label="掌握" width="50">
            <template #default="{ row }">
              <span class="level-dot" :style="{ color: getLevelDot(row.masteryLevel) }">●</span>
            </template>
          </el-table-column>
          <el-table-column prop="questionNo" label="题号" width="60" />
          <el-table-column prop="questionContent" label="题目" min-width="200" />
          <el-table-column prop="knowledgePoint" label="知识点" min-width="140" />
          <el-table-column label="错误类型" width="100">
            <template #default="{ row }">{{ getErrorTypeLabel(row.errorType) }}</template>
          </el-table-column>
          <el-table-column label="掌握程度" width="90">
            <template #default="{ row }">
              <el-tag :type="getLevelTag(row.masteryLevel)" size="small">{{ getLevelLabel(row.masteryLevel) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="correctionCount" label="订正次数" width="80" />
          <el-table-column prop="addTime" label="时间" width="100" />
          <el-table-column label="操作" width="180" fixed="right">
            <template #default="{ row }">
              <el-button type="primary" size="small" link @click="handleDetail(row)">详情</el-button>
              <el-button type="danger" size="small" link @click="handleDelete(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
        <AppPagination v-model:current-page="pageNum" v-model:page-size="pageSize" :total="total" :page-sizes="[10,20,50]" />
      </el-card>
    </template>

    <!-- 今日复习 -->
    <template v-if="activeTab === 'today'">
      <el-card v-if="todayTasks.length === 0 && !todayLoading" class="empty-card">
        <el-empty description="今日没有需要复习的错题，继续保持！">
          <el-button type="primary" @click="handleTabChange('all')">查看全部错题</el-button>
        </el-empty>
      </el-card>

      <div v-else class="review-list">
        <div v-for="item in todayTasks" :key="item.id" class="review-card">
          <el-card>
            <div class="review-header">
              <span class="level-dot" :style="{ color: getLevelDot(item.masteryLevel) }">●</span>
              <span class="review-point">{{ item.knowledgePoint }}</span>
              <el-tag :type="getLevelTag(item.masteryLevel)" size="small">{{ getLevelLabel(item.masteryLevel) }}</el-tag>
            </div>
            <div class="review-question">{{ item.questionContent }}</div>
            <div class="review-answer" v-if="item.studentAnswer">
              <span class="label">你的答案：</span>
              <span class="wrong">{{ item.studentAnswer }}</span>
            </div>
            <div class="review-actions">
              <el-button type="danger" :loading="reviewingId === item.id" @click="handleReview(item, false)">
                还是不会
              </el-button>
              <el-button type="success" :loading="reviewingId === item.id" @click="handleReview(item, true)">
                我已经会了
              </el-button>
            </div>
          </el-card>
        </div>
      </div>
    </template>

    <!-- 详情弹窗 -->
    <el-dialog v-model="detailVisible" title="错题详情" width="600px">
      <template v-if="detailData">
        <el-descriptions :column="2" border>
          <el-descriptions-item label="题号">{{ detailData.questionNo }}</el-descriptions-item>
          <el-descriptions-item label="题型">{{ detailData.questionType }}</el-descriptions-item>
          <el-descriptions-item label="知识点">{{ detailData.knowledgePoint }}</el-descriptions-item>
          <el-descriptions-item label="错误类型">
            <el-tag size="small">{{ getErrorTypeLabel(detailData.errorType) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="掌握程度">
            <el-tag :type="getLevelTag(detailData.masteryLevel)" size="small">{{ getLevelLabel(detailData.masteryLevel) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="订正次数">{{ detailData.correctionCount }}</el-descriptions-item>
          <el-descriptions-item label="题目内容" :span="2">{{ detailData.questionContent }}</el-descriptions-item>
          <el-descriptions-item label="你的答案">
            <span style="color:#f56c6c;font-weight:bold">{{ detailData.studentAnswer }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="正确答案">
            <span v-if="showAnswer" style="color:#67c23a;font-weight:bold">{{ detailData.correctAnswer }}</span>
            <el-button v-else type="primary" size="small" link @click="showAnswer=true">点击查看</el-button>
          </el-descriptions-item>
          <el-descriptions-item label="错误原因" :span="2">{{ detailData.errorReason || '-' }}</el-descriptions-item>
        </el-descriptions>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.mistake-container { padding:20px; max-width:1300px; }

.stat-row { margin-bottom:20px; .stat-card { cursor:pointer; text-align:center; transition:all 0.3s; &:hover{transform:translateY(-2px);} .stat-value{font-size:28px;font-weight:bold;margin-bottom:4px;} .stat-label{color:#999;font-size:13px;} &.danger .stat-value{color:#f56c6c} &.warning .stat-value{color:#e6a23c} &.success .stat-value{color:#67c23a} &.primary .stat-value{color:#409eff} &.today .stat-value{color:#e040fb} &.rate .stat-value{color:#00bcd4} } }

.mistake-tabs { .badge { margin-left:6px; } }
.search-card { margin-bottom:16px; }

.level-dot { font-size:18px; margin-right:4px; vertical-align:middle; }

.review-list { .review-card { margin-bottom:16px; .review-header { display:flex; align-items:center; gap:8px; margin-bottom:12px; .review-point { font-weight:600; color:#409eff; } } .review-question { font-size:15px; margin-bottom:12px; line-height:1.6; } .review-answer { margin-bottom:16px; .label { color:#999; } .wrong { color:#f56c6c; font-weight:bold; text-decoration:line-through; } } .review-actions { display:flex; gap:12px; justify-content:flex-end; } } }

.empty-card { margin-top:40px; }
</style>