<script setup lang="ts">
import { computed } from 'vue'
import type { WeeklyStudy } from '@/api/exam'

const props = defineProps<{
  report: WeeklyStudy
  eyebrow: string
  title: string
  subjectLabel?: string
  sub: string
  rate: string
  rateChange?: number | null
}>()

const assessed = computed(() => (props.report.current.graded || 0) + (props.report.current.blank || 0))
</script>

<template>
  <header class="report-hero">
    <div class="hero-copy">
      <span class="hero-eyebrow">{{ eyebrow }}</span>
      <h1>{{ title }}<span v-if="subjectLabel" class="hero-subject"> · {{ subjectLabel }}</span></h1>
      <p class="hero-sub">{{ sub }}</p>
    </div>
    <div class="hero-score">
      <b>{{ rate }}</b>
      <span>有效题正确率</span>
      <em v-if="rateChange != null" :class="rateChange >= 0 ? 'up' : 'down'">{{ rateChange >= 0 ? '▲' : '▼' }} {{ Math.abs(rateChange) }} pt</em>
    </div>
    <div class="hero-strip">
      <div><b>{{ report.current.papers }}</b><span>批改记录</span></div>
      <div><b>{{ report.current.papersWithResults }}</b><span>含逐题结果</span></div>
      <div><b>{{ assessed }}</b><span>纳入分析题数</span></div>
      <div><b>{{ report.current.graded }}</b><span>已批改题数</span></div>
    </div>
  </header>
</template>

<style scoped src="@/styles/report-sheet.css"></style>
