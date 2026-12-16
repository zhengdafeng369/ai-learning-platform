<script setup lang="ts">
import type { StudyEvidence, WeeklyStudy } from '@/api/exam'
import { dateLabel, percent } from '../weeklyReportFormat'

defineProps<{ report: WeeklyStudy }>()
const emit = defineEmits<{ (event: 'open-evidence', title: string, entries: StudyEvidence[]): void }>()
</script>

<template>
  <div class="profile-overview">
    <section class="panel">
      <div class="section-head">
        <h3>本期概况</h3>
        <span class="muted">{{ dateLabel(report.current.from) }}–{{ dateLabel(report.current.to) }} 对照
          {{ dateLabel(report.previous.from) }}–{{ dateLabel(report.previous.to) }}</span>
      </div>
      <dl class="metrics">
        <div><dt>批改记录数</dt><dd>{{ report.current.papers }}</dd><small>上一期 {{ report.previous.papers }}</small></div>
        <div><dt>有逐题结果的试卷</dt><dd>{{ report.current.papersWithResults }}</dd>
          <small>上一期 {{ report.previous.papersWithResults }}</small></div>
        <div><dt>已判定题数</dt><dd>{{ report.current.graded }}</dd><small>上一期 {{ report.previous.graded }}</small></div>
        <div><dt>正确率</dt><dd>{{ percent(report.current.correct, report.current.graded + report.current.blank) }}</dd>
          <small>上一期 {{ percent(report.previous.correct, report.previous.graded + report.previous.blank) }}</small></div>
        <div><dt>错题 / 未作答 / 未判定</dt><dd>{{ report.current.wrong }} / {{ report.current.blank }} / {{ report.current.review }}</dd>
          <small>上一期 {{ report.previous.wrong }} / {{ report.previous.blank }} / {{ report.previous.review }}</small></div>
        <div v-if="report.reviewActivity"><dt>本期复习记录</dt><dd>{{ report.reviewActivity.attempts }}</dd>
          <small>含 {{ report.reviewActivity.variantAttempts }} 次变式练习</small></div>
      </dl>
    </section>

    <section class="latest panel">
      <div class="section-head">
        <h3>最新一次练习</h3>
        <el-tag v-if="report.latest" type="success" effect="light">已批改</el-tag>
      </div>
      <template v-if="report.latest">
        <p><strong>{{ report.latest.title }}</strong> <span class="muted">{{ report.latest.time.slice(0, 10) }}</span></p>
        <p>{{ report.latest.graded }} 题已判定 · 正确率 {{ percent(report.latest.correct, report.latest.graded) }}
          <span v-if="report.latest.priorGraded" class="muted">上次同科 {{ percent(report.latest.priorCorrect, report.latest.priorGraded) }}</span>
        </p>
        <ul v-if="report.latest.improvement.length" class="progress-list">
          <li v-for="item in report.latest.improvement" :key="item">{{ item }}</li>
        </ul>
        <el-button v-if="report.latest.evidence.length" text type="primary"
                   @click="emit('open-evidence', '本次练习错题', report.latest.evidence)">查看本次错题</el-button>
      </template>
      <p v-else class="muted">所选周期尚无带逐题结果的试卷。</p>
    </section>
  </div>
</template>

<style scoped src="../weekly-profile.css"></style>
