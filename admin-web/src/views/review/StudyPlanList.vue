<script setup lang="ts">
import { Calendar } from '@element-plus/icons-vue'
import type { ReviewStats } from '@/api/exam'
import { STAGE_LABELS, stageShort, stateLabel, stateTagType } from './mistakeReview'
import { entryName, subjectLabel, type ReviewEntry } from './useStudyPlan'

interface DayPlan { tasks: ReviewEntry[]; used: number; queued: number }
interface UpcomingDay { date: string; names: string[]; used: number; queued: number; done: number }

defineProps<{
  weekText: string
  day: string
  busy: boolean
  canPractice: boolean
  todayPlan: DayPlan
  todayDone: ReviewEntry[]
  upcoming: UpcomingDay[]
  monthlyEntries: ReviewEntry[]
  monthlyDone: number
  monthEndDate: string
  stats?: ReviewStats
}>()

const emit = defineEmits<{ 'open-review': [entry: ReviewEntry] }>()
const limit = defineModel<number>('limit', { required: true })
</script>

<template>
  <div class="plan-grid">
    <el-card shadow="never" class="today-card">
      <template #header>
        <div class="study-header">
          <div><h2>今日任务</h2><time :datetime="day">{{ weekText }} · {{ day }}</time></div>
          <label>每日预计用时
            <el-select v-model="limit" style="width:110px" aria-label="每日预计用时">
              <el-option v-for="amount in [10, 15, 20]" :key="amount" :label="`${amount} 分钟`" :value="amount" />
            </el-select>
          </label>
        </div>
      </template>
      <div class="study-metrics">
        <div><strong>{{ todayPlan.used }}<small> / {{ limit }} 分钟</small></strong><span>预计用时</span></div>
        <div><strong>{{ todayPlan.tasks.length }}</strong><span>待做任务</span></div>
        <div><strong>{{ todayDone.length }}</strong><span>已完成</span></div>
      </div>
      <p v-if="todayPlan.queued">另有 {{ todayPlan.queued }} 项到期任务顺延，之后优先安排。</p>
      <el-empty v-if="!todayPlan.tasks.length && !todayDone.length && !busy" description="今天没有待复习任务" />
      <div v-for="entry in todayPlan.tasks" :key="entry.id" class="study-row">
        <div class="row-main">
          <strong>{{ entryName(entry) }}</strong>
          <p>{{ subjectLabel(entry.record.subject) }} · {{ STAGE_LABELS[entry.stage] }} · {{ entry.minutes }} 分钟
            <span v-if="entry.record.state === 'fixed'"> · 月度抽查</span></p>
        </div>
        <div class="row-tags">
          <el-tag size="small" effect="plain">{{ stageShort(entry.stage) }}</el-tag>
          <el-tag size="small" :type="stateTagType(entry.record.state)">{{ stateLabel(entry.record.state) }}</el-tag>
          <el-button v-if="canPractice" type="primary" plain @click="emit('open-review', entry)">开始复习</el-button>
        </div>
      </div>
      <!-- 已完成按槽位展示：同一天早/中/晚各自打勾，提交其中一条不会连带另外两条。 -->
      <div v-for="entry in todayDone" :key="entry.id" class="study-row">
        <span>✓ {{ entryName(entry) }} · {{ stageShort(entry.stage) }}</span>
        <el-tag type="success">今日已完成</el-tag>
      </div>
    </el-card>
    <el-card shadow="never" class="upcoming-card">
      <template #header>
        <h2><el-icon><Calendar /></el-icon>未来 7 天</h2>
        <p>作答结果会调整后续安排。</p>
      </template>
      <div v-for="entry in upcoming" :key="entry.date" class="study-row">
        <div class="row-main">
          <time :datetime="entry.date">{{ entry.date }}</time>
          <p>{{ entry.names.join('、') || '暂无计划' }}</p>
        </div>
        <span>{{ entry.used }} 分钟<span v-if="entry.done"> · 已完成 {{ entry.done }} 项</span><span v-if="entry.queued"> · {{ entry.queued }} 项顺延</span></span>
      </div>
    </el-card>
  </div>
  <el-card v-if="monthlyEntries.length" class="monthly-card" shadow="never">
    <template #header>
      <div class="study-header">
        <div>
          <h2>月末回归</h2>
          <time :datetime="monthEndDate">{{ monthEndDate }} · 已修正错题每月回顾一次</time>
        </div>
        <span class="summary">{{ monthlyDone }} / {{ monthlyEntries.length }} 已完成</span>
      </div>
    </template>
    <div v-for="entry in monthlyEntries" :key="entry.id" class="study-row">
      <div class="row-main">
        <strong>{{ entryName(entry) }}</strong>
        <p>{{ subjectLabel(entry.record.subject) }} · 月末回归 · {{ entry.minutes }} 分钟</p>
      </div>
      <div class="row-tags">
        <el-tag size="small" :type="stateTagType(entry.record.state)">{{ stateLabel(entry.record.state) }}</el-tag>
        <el-tag v-if="entry.done" type="success">已完成</el-tag>
        <el-button v-else-if="canPractice" type="primary" plain @click="emit('open-review', entry)">开始回归</el-button>
      </div>
    </div>
  </el-card>
  <el-card v-if="stats" class="stats-card" shadow="never">
    <template #header><h2>月度统计 · {{ stats.month || '本月' }}</h2></template>
    <div class="study-metrics four">
      <div><strong>{{ stats.total }}</strong><span>当月新收集</span></div>
      <div><strong>{{ stats.fixed }}</strong><span>当月已修正</span></div>
      <div><strong>{{ stats.relapse }}</strong><span>当月复发</span></div>
      <div><strong>{{ stats.dormant }}</strong><span>当月休眠</span></div>
    </div>
  </el-card>
</template>

<style scoped>
h2 { margin: 0; font-size: 18px; }
.plan-grid { display: grid; grid-template-columns: minmax(0, 1.55fr) minmax(0, 1fr); align-items: start; gap: 18px; }
.study-header, .study-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px 16px; }
.study-header label { display: flex; flex-wrap: wrap; gap: 7px; align-items: center; color: var(--el-text-color-secondary); }
.study-header time { display: block; margin-top: 5px; color: var(--el-text-color-secondary); }
.study-row p, .upcoming-card p, .summary { margin: 5px 0 0; color: var(--el-text-color-secondary); line-height: 1.6; font-size: 13px; }
.study-row { padding: 12px 0; border-top: 1px solid var(--el-border-color-lighter); overflow-wrap: anywhere; }
.row-main { min-width: 0; }
.row-tags { display: inline-flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.upcoming-card h2 { display: flex; align-items: center; gap: 8px; }
.upcoming-card :deep(.el-card__body) { padding-block: 0; }
.upcoming-card .study-row:first-child { border-top: 0; }
.upcoming-card time { font-weight: 650; font-variant-numeric: tabular-nums; }
.study-metrics { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; }
.study-metrics.four { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.study-metrics > div { padding: clamp(8px, 1.4vw, 16px); background: #eef5ef; border-radius: 10px; }
.study-metrics strong, .study-metrics span { display: block; }
.study-metrics strong { color: #245642; font-size: clamp(20px, 2.4vw, 30px); }
.study-metrics small { font-size: 12px; font-weight: 500; }
.study-metrics span { margin-top: 3px; color: var(--el-text-color-secondary); font-size: 13px; }
.stats-card { margin-top: 18px; }
.monthly-card { margin-top: 18px; }
@media (max-width: 960px) {
  .plan-grid { grid-template-columns: minmax(0, 1fr); }
  .study-metrics.four { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
