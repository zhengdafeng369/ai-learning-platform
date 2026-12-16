<script setup lang="ts">
import { computed } from 'vue'
import type { WeeklyStudy } from '@/api/exam'
import StudyRadar from '@/components/StudyRadar.vue'
import {
  accuracy, difficultyRowsOf, levelProfileOf, radarAxesOf, rateTone, type BaselineCell,
} from '../parentReportFormat'

const props = defineProps<{
  report?: WeeklyStudy
  subjectLabels: Record<string, string>
  subjectRows: { subject: string; graded: number; correct: number; blank: number }[]
  baselineCells: BaselineCell[]
  baselineConclusion: string
  difficultySummary?: string
}>()

const radarAxes = computed(() => radarAxesOf(props.subjectRows, props.subjectLabels))
const difficultyRows = computed(() => difficultyRowsOf(props.report))
const levelProfile = computed(() => levelProfileOf(props.report?.levelProfile))
</script>

<template>
  <section class="report-section">
    <div class="section-head"><span class="index">02</span><h2>学习表现</h2></div>
    <div class="block baseline-block" v-if="report?.baseline">
      <h3>基线对比</h3>
      <div class="baseline-grid">
        <div v-for="cell in baselineCells" :key="cell.key" :class="['baseline-cell', { 'is-empty': cell.value === '—' }]">
          <span class="baseline-label">{{ cell.label }}</span>
          <b class="baseline-value">{{ cell.value }}</b>
          <small class="baseline-note">{{ cell.note }}</small>
        </div>
      </div>
      <p v-if="baselineConclusion" class="baseline-verdict">{{ baselineConclusion }}</p>
    </div>
    <div class="block" v-if="subjectRows.length">
      <h3>各学科正确率</h3>
      <div class="bar-list">
        <div v-for="row in subjectRows" :key="row.subject" class="bar-row">
          <span class="bar-name">{{ subjectLabels[row.subject] || row.subject }}</span>
          <div class="bar-track"><i :class="rateTone(row.correct, row.graded + row.blank)" :style="{ width: accuracy(row.correct, row.graded + row.blank) }" /></div>
          <b class="bar-value">{{ accuracy(row.correct, row.graded + row.blank) }}</b>
          <small class="bar-count">{{ row.correct }}/{{ row.graded + row.blank }}</small>
        </div>
      </div>
    </div>
    <div class="block" v-if="radarAxes.length >= 3">
      <h3>学科掌握雷达</h3>
      <StudyRadar :axes="radarAxes" />
    </div>
    <div class="block" v-if="difficultyRows.length">
      <h3>题目难度结构</h3>
      <p v-if="difficultySummary" class="dimension-note">{{ difficultySummary }}</p>
      <div class="bar-list">
        <div v-for="row in difficultyRows" :key="row.level" class="bar-row">
          <span class="bar-name">{{ row.label }}</span>
          <div class="bar-track"><i :class="rateTone(row.correct, row.total)" :style="{ width: row.rate }" /></div>
          <b class="bar-value">{{ row.rate }}</b>
          <small class="bar-count">{{ row.correct }}/{{ row.total }}</small>
        </div>
      </div>
    </div>
    <div class="block level-profile" v-if="levelProfile">
      <h3>学科分层</h3>
      <p class="dimension-note">当前分层为<span class="tag">{{ levelProfile.name }}</span>，判定置信度{{ levelProfile.confidence }}。</p>
      <div class="bar-list">
        <div class="bar-row">
          <span class="bar-name">简单题</span>
          <div class="bar-track"><i :class="levelProfile.easy.tone" :style="{ width: levelProfile.easy.width }" /></div>
          <b class="bar-value">{{ levelProfile.easy.text }}</b>
          <small class="bar-count">{{ levelProfile.easy.count }}</small>
        </div>
        <div class="bar-row">
          <span class="bar-name">中档题</span>
          <div class="bar-track"><i :class="levelProfile.middle.tone" :style="{ width: levelProfile.middle.width }" /></div>
          <b class="bar-value">{{ levelProfile.middle.text }}</b>
          <small class="bar-count">{{ levelProfile.middle.count }}</small>
        </div>
      </div>
      <p v-if="levelProfile.detail" class="dimension-note">{{ levelProfile.detail }}</p>
      <p class="block-note">{{ levelProfile.note }}</p>
    </div>
  </section>
</template>

<style scoped src="@/styles/report-sheet.css"></style>
