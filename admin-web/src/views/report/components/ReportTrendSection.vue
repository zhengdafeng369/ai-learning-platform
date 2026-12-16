<script setup lang="ts">
import StudyTrend from '@/components/StudyTrend.vue'

defineProps<{
  weeks: { label: string; overall: number | null; subject: number | null }[]
  subjectName?: string
}>()
</script>

<template>
  <section v-if="weeks.some(week => week.overall != null)" class="report-section">
    <div class="section-head"><span class="index">03</span><h2>近 8 周正确率趋势</h2></div>
    <StudyTrend :weeks="weeks" :subject-name="subjectName" />
  </section>
</template>

<style scoped src="@/styles/report-sheet.css"></style>
