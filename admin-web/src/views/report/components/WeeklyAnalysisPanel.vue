<script setup lang="ts">
import { computed } from 'vue'
import type { StudyEvidence, WeeklyStudy } from '@/api/exam'
import { per20, percent } from '../weeklyReportFormat'

const props = defineProps<{ report: WeeklyStudy }>()
const emit = defineEmits<{ (event: 'open-evidence', title: string, entries: StudyEvidence[]): void }>()

const maxBar = computed(() => props.report
  ? Math.max(1, ...props.report.causes.flatMap(c => [per20(c.current, props.report.current.graded),
      per20(c.previous, props.report.previous.graded)]))
  : 1)
const barWidth = (count: number, total: number) => percent(per20(count, total), maxBar.value)
const causeRate = (count: number, total: number) => total
  ? `${per20(count, total).toFixed(1)} 次 / 20 题（实际 ${count}/${total}）`
  : '无已判定作答'
const gains = computed(() => (props.report.points || []).filter(point =>
  ['掌握有提升', '有进步迹象'].includes(point.change)).slice(0, 4))
const priority = computed(() => (props.report.points || []).find(point =>
  point.tier === '基础' && point.evidence.length && point.currentStatus !== '基本掌握'))
</script>

<template>
  <div class="analysis-grid">
    <section class="panel">
      <div class="section-head"><h3>错因变化</h3><span class="muted">每 20 道已判定题的错因次数</span></div>
      <div v-if="report.causes.length" class="bars">
        <p class="muted">为便于比较题量不同的周期，将实际错因次数除以答对和答错的总题数，再乘以 20，保留一位小数。括号内是实际错因次数和统计题数。未作答和未判定题单列。</p>
        <div class="legend"><span>所选周期</span><span>上一期</span></div>
        <button v-for="cause in report.causes" :key="cause.name" class="cause" type="button"
                @click="emit('open-evidence', cause.name + ' · 错题样例', cause.evidence)">
          <strong>{{ cause.name }}</strong>
          <span class="bar-line">
            <span class="track"><span :style="{ width: barWidth(cause.current, report.current.graded) }" /></span>
            <span>{{ causeRate(cause.current, report.current.graded) }}</span>
          </span>
          <span class="bar-line prior">
            <span class="track"><span :style="{ width: barWidth(cause.previous, report.previous.graded) }" /></span>
            <span>{{ causeRate(cause.previous, report.previous.graded) }}</span>
          </span>
        </button>
      </div>
      <p v-else class="muted">这两个时段暂无可统计的错题。</p>
    </section>

    <section class="panel">
      <div class="section-head"><h3>知识点进步</h3></div>
      <div v-for="point in gains" :key="point.id" class="gain">
        <strong>{{ point.name }}</strong> <el-tag size="small" type="success">{{ point.change }}</el-tag>
        <p>此前 {{ point.historicalCorrect }}/{{ point.historicalCount }} → 本期 {{ point.currentCorrect }}/{{ point.currentCount }}</p>
        <el-button v-if="point.evidence.length" link type="primary" @click="emit('open-evidence', point.name, point.evidence)">查看对应错题</el-button>
      </div>
      <p v-if="!gains.length" class="muted">本期还没有可对照的掌握提升。新卷批改后会更新。</p>
      <div v-if="priority" class="priority">
        <strong>优先巩固 · {{ priority.name }}</strong>
        <p>{{ priority.currentCount ? '本期' : '此前' }}
          {{ priority.currentCount || priority.historicalCount }} 题答对
          {{ priority.currentCount ? priority.currentCorrect : priority.historicalCorrect }} 题</p>
        <el-button link type="primary" @click="emit('open-evidence', priority.name, priority.evidence)">查看对应错题</el-button>
      </div>
    </section>
  </div>
</template>

<style scoped src="../weekly-profile.css"></style>
