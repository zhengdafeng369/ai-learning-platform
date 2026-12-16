<script setup lang="ts">
import type { MasteryPoint } from '@/api/exam'
import { rateTone } from '../parentReportFormat'

defineProps<{
  points: MasteryPoint[]
  subjectLabels: Record<string, string>
  /** 教师端可跳转原题，行动卡以外的重点卡片会多一行样本与证据说明。 */
  showEvidence?: boolean
}>()
</script>

<template>
  <div class="block" v-if="points.length">
    <h3>当前最需要关注的三个问题</h3>
    <div class="focus-grid">
      <article v-for="(point, index) in points" :key="point.id" class="focus-card">
        <div class="focus-top">
          <span class="focus-rank">{{ String(index + 1).padStart(2, '0') }}</span>
          <span class="tag">{{ point.status }}</span>
          <strong>{{ point.name }}</strong>
          <small>{{ subjectLabels[point.subject] || point.subject }}</small>
        </div>
        <div class="focus-rate">
          <b>{{ point.rate }}%</b>
          <span>{{ point.recentCorrect }}/{{ point.recentCount }} 题</span>
          <div class="bar-track"><i :class="rateTone(point.recentCorrect, point.recentCount)" :style="{ width: point.rate + '%' }" /></div>
        </div>
        <p>主要表现为{{ point.lastCause || '需要继续观察' }}。</p>
        <p class="evidence" v-if="showEvidence">{{ point.sampleCount < 3 ? '样本较少，暂不下定论。' : '已有多次作答证据，可作为本阶段重点。' }} <span v-if="point.evidence.length">可查看 {{ point.evidence.length }} 道相关题。</span></p>
      </article>
    </div>
  </div>
</template>

<style scoped src="@/styles/report-sheet.css"></style>
