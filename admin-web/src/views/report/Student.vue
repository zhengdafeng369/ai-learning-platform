<script setup lang="ts">
import { reactive, ref, onMounted, computed } from 'vue'
import { ElMessage } from 'element-plus'
import * as echarts from 'echarts'

// ============ 学生选择 ============
const studentList = ref([
  { id: 1, name: '张三' }, { id: 2, name: '李四' }, { id: 3, name: '王五' }
])
const selectedStudentId = ref<number | null>(null)
const selectedStudentName = computed(() => studentList.value.find(s => s.id === selectedStudentId.value)?.name || '')

// ============ 雷达图 ============
const radarRef = ref<HTMLElement | null>(null)
const radarData = ref([
  { name: '代数思维', value: 85, max: 100 },
  { name: '几何直观', value: 45, max: 100 },
  { name: '运算能力', value: 72, max: 100 },
  { name: '数据分析', value: 60, max: 100 },
  { name: '解题策略', value: 55, max: 100 },
  { name: '审题习惯', value: 78, max: 100 }
])

// ============ 知识热力图数据 ============
const heatmapData = ref([
  { name: '二次函数顶点式', rate: 92, level: 'mastered' },
  { name: '一次函数图像', rate: 85, level: 'mastered' },
  { name: '相似三角形判定', rate: 60, level: 'fuzzy' },
  { name: '圆的切线性质', rate: 35, level: 'not' },
  { name: '分式方程', rate: 70, level: 'fuzzy' },
  { name: '因式分解', rate: 88, level: 'mastered' },
  { name: '一元二次方程', rate: 42, level: 'not' },
  { name: '平行四边形判定', rate: 75, level: 'fuzzy' }
])

// ============ 错误类型饼图 ============
const pieRef = ref<HTMLElement | null>(null)
const errorTypeData = ref([
  { name: '知识点缺失', value: 35 },
  { name: '概念混淆', value: 20 },
  { name: '计算失误', value: 25 },
  { name: '审题不清', value: 15 },
  { name: '解题策略不当', value: 5 }
])

// ============ 学习习惯 ============
const habitData = ref([
  { name: '审题习惯', score: 72, comment: '中等，有提升空间' },
  { name: '草稿使用', score: 58, comment: '需加强，建议多动笔' },
  { name: '答题完整性', score: 80, comment: '良好' },
  { name: '书写规范性', score: 88, comment: '优秀' }
])

// ============ 进步折线图 ============
const lineRef = ref<HTMLElement | null>(null)
const progressData = ref([
  { date: '3月', 代数: 60, 几何: 40, 运算: 65 },
  { date: '4月', 代数: 70, 几何: 42, 运算: 70 },
  { date: '5月', 代数: 80, 几何: 45, 运算: 72 },
  { date: '6月', 代数: 85, 几何: 48, 运算: 75 }
])

// ============ 核心总结 ============
const summary = ref({
  positioning: '逻辑型学习者，代数直觉优秀，但几何空间想象力是明显短板',
  advice: '建议启动"图形思维专项训练"，用三周时间集中攻克辅助线构建方法',
  nextFocus: ['圆的切线性质', '一元二次方程应用', '相似三角形证明']
})

// ============ 初始化图表 ============
const initRadarChart = () => {
  if (!radarRef.value) return
  const chart = echarts.init(radarRef.value)
  chart.setOption({
    radar: {
      indicator: radarData.value.map(d => ({ name: d.name, max: d.max })),
      center: ['50%', '55%'],
      radius: '70%'
    },
    series: [{
      type: 'radar',
      data: [{ value: radarData.value.map(d => d.value), name: '当前能力', areaStyle: { color: 'rgba(64,158,255,0.2)' } }]
    }]
  })
}

const initPieChart = () => {
  if (!pieRef.value) return
  const chart = echarts.init(pieRef.value)
  chart.setOption({
    tooltip: { trigger: 'item' },
    series: [{
      type: 'pie',
      radius: ['45%', '70%'],
      center: ['50%', '55%'],
      data: errorTypeData.value.map(d => ({ value: d.value, name: d.name })),
      emphasis: { itemStyle: { shadowBlur: 10, shadowOffsetX: 0, shadowColor: 'rgba(0,0,0,0.5)' } }
    }]
  })
}

const initLineChart = () => {
  if (!lineRef.value) return
  const chart = echarts.init(lineRef.value)
  chart.setOption({
    tooltip: { trigger: 'axis' },
    legend: { data: ['代数', '几何', '运算'] },
    xAxis: { type: 'category', data: progressData.value.map(d => d.date) },
    yAxis: { type: 'value', min: 0, max: 100 },
    series: [
      { name: '代数', type: 'line', data: progressData.value.map(d => d.代数), smooth: true },
      { name: '几何', type: 'line', data: progressData.value.map(d => d.几何), smooth: true },
      { name: '运算', type: 'line', data: progressData.value.map(d => d.运算), smooth: true }
    ]
  })
}

const fetchData = () => {
  // TODO: 调用真实接口
  setTimeout(() => {
    initRadarChart()
    initPieChart()
    initLineChart()
  }, 100)
}

const handleStudentChange = () => {
  if (selectedStudentId.value) {
    ElMessage.info(`正在加载「${selectedStudentName.value}」的学情数据...`)
    fetchData()
  }
}

const getHeatLevel = (level: string) => {
  switch (level) {
    case 'mastered': return { color: '#67c23a', text: '已掌握' }
    case 'fuzzy': return { color: '#e6a23c', text: '模糊' }
    case 'not': return { color: '#f56c6c', text: '未掌握' }
    default: return { color: '#909399', text: '未知' }
  }
}

onMounted(() => {
  fetchData()
})
</script>

<template>
  <div class="student-profile">
    <!-- 学生选择 -->
    <el-card class="select-card">
      <el-form inline>
        <el-form-item label="选择学生">
          <el-select v-model="selectedStudentId" placeholder="请选择学生" @change="handleStudentChange" clearable style="width:200px">
            <el-option v-for="s in studentList" :key="s.id" :label="s.name" :value="s.id" />
          </el-select>
        </el-form-item>
      </el-form>
    </el-card>

    <template v-if="selectedStudentId">
      <!-- 核心总结 -->
      <el-card class="summary-card">
        <div class="summary-header">
          <h3>{{ selectedStudentName }} · 学情深度诊断报告</h3>
        </div>
        <div class="summary-content">
          <div class="summary-item">
            <div class="summary-label">核心定位</div>
            <div class="summary-text">{{ summary.positioning }}</div>
          </div>
          <div class="summary-item">
            <div class="summary-label">教学建议</div>
            <div class="summary-text primary">{{ summary.advice }}</div>
          </div>
          <div class="summary-item">
            <div class="summary-label">优先攻克</div>
            <div class="summary-tags">
              <el-tag v-for="f in summary.nextFocus" :key="f" type="danger" size="small" style="margin-right:8px">{{ f }}</el-tag>
            </div>
          </div>
        </div>
      </el-card>

      <el-row :gutter="16">
        <!-- 能力雷达图 -->
        <el-col :span="12">
          <el-card>
            <template #header><span class="card-title">能力雷达图</span></template>
            <div ref="radarRef" style="height:350px" />
          </el-card>
        </el-col>

        <!-- 错误类型分布 -->
        <el-col :span="12">
          <el-card>
            <template #header><span class="card-title">错误类型分布</span></template>
            <div ref="pieRef" style="height:350px" />
          </el-card>
        </el-col>
      </el-row>

      <el-row :gutter="16" style="margin-top:16px">
        <!-- 知识热力图 -->
        <el-col :span="14">
          <el-card>
            <template #header><span class="card-title">知识点掌握热力图</span></template>
            <div class="heatmap">
              <div v-for="item in heatmapData" :key="item.name" class="heatmap-item">
                <div class="heatmap-name">{{ item.name }}</div>
                <div class="heatmap-bar">
                  <div class="heatmap-fill" :style="{ width: item.rate + '%', background: getHeatLevel(item.level).color }" />
                </div>
                <div class="heatmap-rate">{{ item.rate }}%</div>
                <el-tag :color="getHeatLevel(item.level).color" size="small" effect="dark">{{ getHeatLevel(item.level).text }}</el-tag>
              </div>
            </div>
          </el-card>
        </el-col>

        <!-- 学习习惯 -->
        <el-col :span="10">
          <el-card>
            <template #header><span class="card-title">学习习惯评估</span></template>
            <div class="habit-list">
              <div v-for="h in habitData" :key="h.name" class="habit-item">
                <div class="habit-header">
                  <span class="habit-name">{{ h.name }}</span>
                  <span class="habit-score" :style="{ color: h.score >= 80 ? '#67c23a' : h.score >= 60 ? '#e6a23c' : '#f56c6c' }">{{ h.score }}</span>
                </div>
                <el-progress :percentage="h.score" :color="h.score >= 80 ? '#67c23a' : h.score >= 60 ? '#e6a23c' : '#f56c6c'" :stroke-width="8" />
                <div class="habit-comment">{{ h.comment }}</div>
              </div>
            </div>
          </el-card>
        </el-col>
      </el-row>

      <!-- 进步趋势 -->
      <el-card style="margin-top:16px">
        <template #header><span class="card-title">进步趋势</span></template>
        <div ref="lineRef" style="height:300px" />
      </el-card>
    </template>

    <el-empty v-else description="请选择一个学生查看学情报告" />
  </div>
</template>

<style scoped lang="scss">
.student-profile { padding:20px; max-width:1400px; }
.select-card { margin-bottom:16px; }
.summary-card { margin-bottom:16px; background:linear-gradient(135deg,#ecf5ff,#fff); .summary-header h3 { margin:0; color:#303133; } .summary-content { margin-top:16px; .summary-item { margin-bottom:12px; .summary-label { font-weight:600; color:#909399; margin-bottom:4px; } .summary-text { font-size:15px; line-height:1.6; &.primary { color:#409eff; } } .summary-tags { margin-top:4px; } } } }
.card-title { font-size:16px; font-weight:600; }
.heatmap { .heatmap-item { display:flex; align-items:center; gap:12px; margin-bottom:12px; .heatmap-name { width:130px; text-align:right; font-size:13px; } .heatmap-bar { flex:1; height:16px; background:#f0f0f0; border-radius:8px; overflow:hidden; .heatmap-fill { height:100%; border-radius:8px; transition:width 0.5s; } } .heatmap-rate { width:40px; font-size:13px; color:#666; } } }
.habit-list { .habit-item { margin-bottom:20px; .habit-header { display:flex; justify-content:space-between; margin-bottom:6px; .habit-name { font-weight:600; } .habit-score { font-size:20px; font-weight:bold; } } .habit-comment { color:#999; font-size:13px; margin-top:4px; } } }
</style>