<script setup lang="ts">
import { computed } from 'vue'
import type { StudyEvidence, WeeklyStudy } from '@/api/exam'
import { percent } from '../weeklyReportFormat'

const props = defineProps<{ report: WeeklyStudy }>()
const emit = defineEmits<{ (event: 'open-evidence', title: string, entries: StudyEvidence[]): void }>()

const weakPoints = computed(() => (props.report.points ?? [])
  .filter(point => point.currentCount > point.currentCorrect && point.evidence.length)
  .slice(0, 6))
const linkedWeakPoints = computed(() => {
  const points = weakPoints.value
  const evidenceKeys = (point: typeof points[number]) =>
    new Set(point.evidence.map(item => `${item.practiceId}:${item.questionId}`))
  return points.flatMap((from, index) => {
    const keys = evidenceKeys(from)
    return points.slice(index + 1).flatMap(to => {
      const evidence = to.evidence.filter(item => keys.has(`${item.practiceId}:${item.questionId}`))
      return evidence.length ? [{ from, to, evidence }] : []
    })
  })
})
</script>

<template>
  <section class="panel">
    <div class="section-head"><h3>作答行为与能力证据</h3></div>
    <p>本期已有 {{ report.current.papersWithResults }} 份练习可查看。
      确认未作答 {{ report.current.blank }} 题，另有 {{ report.current.review }} 题待定。
      含确认空白的正确率为 {{ percent(report.current.correct, report.current.graded + report.current.blank) }}。</p>
    <h4>本期需要巩固的知识点</h4>
    <ul v-if="weakPoints.length">
      <li v-for="point in weakPoints" :key="point.id">
        {{ point.name }}（答对 {{ point.currentCorrect }} / {{ point.currentCount }}）
        <el-button link type="primary" @click="emit('open-evidence', point.name, point.evidence)">查看错题证据</el-button>
      </li>
    </ul>
    <p v-else class="muted">当前没有足够的错题证据定位本期薄弱点。</p>
    <template v-if="linkedWeakPoints.length">
      <h4>在同一道错题中共同出现的知识点</h4>
      <ul>
        <li v-for="link in linkedWeakPoints" :key="`${link.from.id}:${link.to.id}`">
          {{ link.from.name }} ↔ {{ link.to.name }}
          <el-button link type="primary" @click="emit('open-evidence', link.from.name + ' / ' + link.to.name, link.evidence)">查看同题证据</el-button>
        </li>
      </ul>
    </template>
  </section>
</template>

<style scoped src="../weekly-profile.css"></style>
