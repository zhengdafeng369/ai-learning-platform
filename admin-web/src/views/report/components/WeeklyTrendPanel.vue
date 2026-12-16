<script setup lang="ts">
import { computed, ref } from 'vue'
import type { StudyEvidence, StudyOutcome, WeeklyStudy } from '@/api/exam'
import MathText from '@/components/MathText.vue'
import { calendarDate, complexityLabels, outcomeLabels, percent } from '../weeklyReportFormat'

const props = defineProps<{ report: WeeklyStudy; period: 'week' | 'month' | 'quarter' }>()
const emit = defineEmits<{ (event: 'view-question', question: StudyEvidence): void }>()

const trendId = ref('')
const pointTrend = computed(() => props.report.pointTrends?.find(item => item.id === trendId.value)
  ?? props.report.pointTrends?.[0])
const pointTimeline = computed(() => {
  const groups = new Map<string, { correct: number; assessed: number }>()
  for (const observation of pointTrend.value?.observations ?? []) {
    const day = observation.time.slice(0, 10)
    const date = new Date(day + 'T00:00:00Z')
    if (props.period === 'week') date.setUTCDate(date.getUTCDate() - (date.getUTCDay() + 6) % 7)
    const key = props.period === 'week' ? calendarDate(date.toISOString())
      : props.period === 'month' ? day.slice(0, 7)
        : `${day.slice(0, 4)} 年第 ${Math.ceil((date.getUTCMonth() + 1) / 3)} 季度`
    const row = groups.get(key) ?? { correct: 0, assessed: 0 }
    if (observation.outcome === 'correct') row.correct++
    if (['correct', 'wrong'].includes(observation.outcome)) row.assessed++
    groups.set(key, row)
  }
  return [...groups.entries()].slice(0, 8).reverse()
})
</script>

<template>
  <section v-if="pointTrend" class="panel">
    <div class="section-head">
      <h3>逐题知识点表现</h3>
      <el-select :model-value="pointTrend.id" aria-label="选择知识点" @update:model-value="trendId = $event">
        <el-option v-for="item in report.pointTrends" :key="item.id" :label="item.name" :value="item.id" />
      </el-select>
    </div>
    <p>本期各应用复杂度的正确率</p>
    <div class="complexity-counts">
      <span v-for="row in pointTrend.complexityResults" :key="row.level">
        {{ complexityLabels[row.level] }} {{ percent(row.correct, row.graded + row.blank) }}
        （{{ row.correct }}/{{ row.graded + row.blank }}）
      </span>
    </div>
    <h4>最近八个有记录的周期</h4>
    <ul class="complexity-chart">
      <li v-for="[date, item] in pointTimeline" :key="date">
        <div class="complexity-heading">
          <strong>{{ date }}</strong>
          <span>{{ percent(item.correct, item.assessed) }} · {{ item.correct }}/{{ item.assessed }} 条可判定证据</span>
        </div>
        <div class="complexity-track" aria-hidden="true">
          <span data-outcome="correct" :style="{ width: item.assessed ? percent(item.correct, item.assessed) : '0%' }" />
        </div>
      </li>
    </ul>
    <el-table :data="pointTrend.observations" max-height="360" size="small">
      <el-table-column prop="time" label="考试或练习完成时间" min-width="140" />
      <el-table-column label="来源题" min-width="140">
        <template #default="{ row }">
          <el-button link type="primary" @click="emit('view-question', row.question)">
            第 {{ row.question.questionNo }} 题 {{ row.subquestion }}
          </el-button>
        </template>
      </el-table-column>
      <el-table-column label="表现" min-width="95">
        <template #default="{ row }">{{ outcomeLabels[row.outcome as StudyOutcome] }}</template>
      </el-table-column>
      <el-table-column label="作答依据" min-width="200">
        <template #default="{ row }"><MathText :text="row.basis || '—'" /></template>
      </el-table-column>
    </el-table>
  </section>
  <section v-else class="panel">
    <div class="section-head"><h3>逐题知识点表现</h3></div>
    <p class="muted">所选范围暂无已关联到本地知识点的逐题证据。</p>
  </section>
</template>

<style scoped src="../weekly-profile.css"></style>
