<script setup lang="ts">
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'
import { UserFilled, OfficeBuilding, Calendar, TrendCharts } from '@element-plus/icons-vue'
import * as echarts from 'echarts'
import PaperSourceAccounts from './PaperSourceAccounts.vue'
import WorkspacePageHeader from '@/components/WorkspacePageHeader.vue'
import request from '@/utils/request'
import { useUserStore } from '@/stores/modules/user'

type Activity = { kind: 'login' | 'course' | 'institution' | 'role'; name: string; time: string }
type Overview = {
  today: string
  users: number | string
  institutions: number | string
  activeToday: number | string
  courses: number | string
  trend: { date: string; count: number | string | null }[]
  activities: Activity[]
  zxxkUsage?: { action: string; today: number | string; period: number | string }[]
  ocrUsage?: { provider: string; today: number | string; period: number | string;
    rejected: number | string; unknown: number | string }[]
}

const user = useUserStore()
const data = ref<Overview>()
const days = ref<7 | 30>(7)
const loading = ref(false)
const failed = ref(false)
const chartRef = ref<HTMLDivElement>()
let chart: echarts.ECharts | undefined
let resize: ResizeObserver | undefined
let generation = 0
const teacher = computed(() => (user.userInfo?.role || user.userInfo?.userType) === 'TEACHER')
const platform = computed(() => user.userInfo?.role === 'SUPER_ADMIN')
const stats = computed(() => [
  { title: '总用户数', value: data.value?.users, icon: UserFilled, color: '#e6f7ff', route: platform.value ? '/user' : undefined },
  { title: '机构数', value: data.value?.institutions, icon: OfficeBuilding, color: '#f0f9eb', route: platform.value ? '/tenant' : undefined },
  { title: '今日活跃', value: data.value?.activeToday, icon: TrendCharts, color: '#fff0e6', tip: '今日登录账号数，单个账号只计算一次' },
  { title: '课程总数', value: data.value?.courses, icon: Calendar, color: '#f3e8ff' },
])
const ocrUsage = computed(() => data.value?.ocrUsage ?? [])
const ocrToday = computed(() => ocrUsage.value.reduce((sum, row) => sum + Number(row.today), 0))
const ocrPeriod = computed(() => ocrUsage.value.reduce((sum, row) => sum + Number(row.period), 0))
const weekday = computed(() => data.value?.today
  ? new Intl.DateTimeFormat('zh-CN', { weekday: 'long', timeZone: 'Asia/Shanghai' })
    .format(new Date(`${data.value.today}T00:00:00+08:00`)) : '')
const hasUnknownDays = computed(() => data.value?.trend.some(point => point.count === null))

function activityText(event: Activity) {
  switch (event.kind) {
    case 'login': return `用户「${event.name}」登录了系统`
    case 'course': return `新增课程「${event.name}」`
    case 'institution': return `机构「${event.name}」注册`
    case 'role': return `角色「${event.name}」资料更新`
  }
}

function renderChart() {
  const trend = data.value?.trend ?? []
  chart?.setOption({
    tooltip: { trigger: 'axis', formatter: '{b}<br/>{a}：{c}' },
    grid: { top: 25, left: 50, right: 22, bottom: 32 },
    xAxis: { type: 'category', data: trend.map(point => point.date.slice(5)), boundaryGap: false },
    yAxis: { type: 'value', minInterval: 1 },
    series: [{ name: '登录用户', type: 'line', data: trend.map(point => point.count == null ? null : Number(point.count)), smooth: true,
      itemStyle: { color: teacher.value ? '#28654e' : '#4c6be1' }, areaStyle: { opacity: 0.18 } }],
  })
}

async function load() {
  const requestId = ++generation
  loading.value = true
  failed.value = false
  try {
    const response: { data: Overview } = await request({ url: '/api/dashboard', method: 'get', params: { days: days.value } })
    if (requestId !== generation) return
    data.value = response.data
    renderChart()
  } catch {
    if (requestId === generation) failed.value = true
  } finally {
    if (requestId === generation) loading.value = false
  }
}

onMounted(() => {
  if (chartRef.value) {
    chart = echarts.init(chartRef.value)
    resize = new ResizeObserver(() => chart?.resize())
    resize.observe(chartRef.value)
    renderChart()
  }
})
onActivated(() => { chart?.resize(); void load() })
onDeactivated(() => { generation++; loading.value = false })
onBeforeUnmount(() => { generation++; resize?.disconnect(); chart?.dispose() })
watch(days, load)
</script>

<template>
  <div class="dashboard" :class="{ 'role-workspace teacher-dashboard': teacher }">
    <WorkspacePageHeader v-if="teacher" title="控制台"
      :description="`欢迎回来，${user.userInfo?.userName || '老师'}！`">
      <div v-if="data" class="dashboard-date">
        <el-icon aria-hidden="true"><Calendar /></el-icon>
        <time :datetime="data.today">{{ data.today }}</time>
        <span>{{ weekday }}</span>
      </div>
    </WorkspacePageHeader>
    <div v-else class="welcome">
      <h2>欢迎回来，{{ user.userInfo?.userName || '用户' }}！</h2>
      <div v-if="data" class="today"><strong>{{ data.today }}</strong><span>{{ weekday }}</span></div>
    </div>
    <el-alert v-if="failed" type="error" :closable="false" title="控制台数据加载失败">
      <el-button link type="primary" @click="load">重试</el-button>
    </el-alert>
    <el-row :gutter="20" class="stats" v-loading="loading && !data">
      <el-col v-for="stat in stats" :key="stat.title" :xs="24" :sm="12" :md="6">
        <el-card :shadow="teacher ? 'never' : 'hover'">
          <component :is="stat.route ? 'router-link' : 'div'" :to="stat.route" class="stat" :title="stat.tip">
            <span class="stat-icon" :style="teacher ? undefined : { backgroundColor: stat.color }"><el-icon :size="26"><component :is="stat.icon" /></el-icon></span>
            <div><strong>{{ stat.value == null ? '—' : Number(stat.value).toLocaleString('zh-CN') }}</strong><span>{{ stat.title }}</span></div>
          </component>
        </el-card>
      </el-col>
    </el-row>
    <PaperSourceAccounts v-if="platform" />

    <el-card v-if="data?.ocrUsage" class="ocr-usage" v-loading="loading" shadow="never">
      <template #header>
        <div class="card-header">
          <strong>试卷 OCR 调用</strong>
          <router-link v-if="platform" to="/finance/ai-cost">查看 AI 成本明细</router-link>
        </div>
      </template>
      <p>今日 {{ ocrToday.toLocaleString('zh-CN') }} 次 · 近 {{ days }} 天 {{ ocrPeriod.toLocaleString('zh-CN') }} 次</p>
      <el-table :data="ocrUsage" size="small" empty-text="所选周期暂无调用记录">
        <el-table-column prop="provider" label="服务" min-width="125" />
        <el-table-column prop="today" label="今日" min-width="65" />
        <el-table-column prop="period" :label="`近 ${days} 天`" min-width="90" />
        <el-table-column prop="rejected" label="服务拒绝" min-width="95" />
        <el-table-column prop="unknown" label="回执未确认" min-width="105" />
      </el-table>
      <p class="chart-caption">按已入库的试卷识别调用记录统计。失败和重试按现有记录计数，次数不同于机构月度 AI 请求额度。</p>
    </el-card>

    <el-card v-if="data?.zxxkUsage" class="ocr-usage" v-loading="loading" shadow="never">
      <template #header><strong>学科网查询与下载</strong></template>
      <el-table :data="data.zxxkUsage" size="small" empty-text="所选周期暂无学科网记录">
        <el-table-column prop="action" label="操作结果" min-width="165" />
        <el-table-column prop="today" label="今日" min-width="65" />
        <el-table-column prop="period" :label="`近 ${days} 天`" min-width="90" />
      </el-table>
      <p class="chart-caption">按试卷补全日志统计。会员下载目前未接入，选定候选版本表示已完成筛选。</p>
    </el-card>

    <el-row :gutter="20" class="details">
      <el-col :xs="24" :md="16">
        <el-card v-loading="loading" :shadow="teacher ? 'never' : 'always'">
          <template #header>
            <div class="card-header">
              <h2 v-if="teacher">近{{ days }}天访问趋势</h2>
              <strong v-else>近{{ days }}天访问趋势</strong>
              <el-radio-group v-model="days" size="small" aria-label="统计周期">
                <el-radio-button :value="7">周</el-radio-button>
                <el-radio-button :value="30">月</el-radio-button>
              </el-radio-group>
            </div>
          </template>
          <div ref="chartRef" class="chart" aria-label="每日去重登录用户趋势" />
          <p class="chart-caption">按日统计去重登录用户<span v-if="hasUnknownDays">。空白处表示该日缺少完整历史数据</span></p>
        </el-card>
      </el-col>
      <el-col :xs="24" :md="8">
        <el-card v-loading="loading && !data" :shadow="teacher ? 'never' : 'always'">
          <template #header><h2 v-if="teacher">最近活动</h2><strong v-else>最近活动</strong></template>
          <el-timeline v-if="data?.activities.length">
            <el-timeline-item v-for="(activity, index) in data.activities" :key="`${activity.kind}-${activity.time}-${index}`"
                              :timestamp="activity.time.replace('T', ' ').slice(0, 16)" placement="top">
              {{ activityText(activity) }}
            </el-timeline-item>
          </el-timeline>
          <el-empty v-else description="暂无活动" />
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.dashboard { padding: 0 16px; }
.welcome { padding: 26px 32px; margin-bottom: 24px; border-radius: 16px; background: linear-gradient(135deg, #667eea, #764ba2); color: white; display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.welcome h2 { margin: 0; font-size: 24px; }
.today { display: grid; text-align: right; }
.today strong, .stat strong { font-size: 27px; }
.ocr-usage { margin-top: 20px; }
.stats, .details { row-gap: 16px; margin-top: 20px; }
.stat { display: flex; align-items: center; gap: 15px; color: var(--el-text-color-primary); text-decoration: none; }
.stat-icon { width: 54px; height: 54px; border-radius: 12px; display: grid; place-items: center; color: #5365a0; flex-shrink: 0; }
.stat strong, .stat div span { display: block; }
.stat div span, .chart-caption { color: var(--el-text-color-secondary); }
.card-header { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.chart { height: 350px; }
.chart-caption { margin: 0 0 0 6px; font-size: 12px; }
.dashboard.teacher-dashboard { padding: 0; }
.teacher-dashboard .stats, .teacher-dashboard .details { margin-top: 0; }
.dashboard-date {
  display: flex; align-items: center; gap: 8px; flex-wrap: wrap;
  padding: 8px 12px; border: 1px solid #d7e6d9; border-radius: 10px; background: #f5faf4; color: #245642;
}
.teacher-dashboard .stat-icon { background-color: #eef5ef; color: #28654e; }
.teacher-dashboard .stat strong { color: #245642; font-variant-numeric: tabular-nums; }
.teacher-dashboard .card-header { flex-wrap: wrap; }
.teacher-dashboard .chart { height: clamp(250px, 32vw, 340px); }
</style>
