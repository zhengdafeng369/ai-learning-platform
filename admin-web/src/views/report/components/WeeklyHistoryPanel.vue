<script setup lang="ts">
import { computed } from 'vue'
import type { StudyEvidence, WeeklyStudy } from '@/api/exam'
import { dateLabel, outcomeLabels } from '../weeklyReportFormat'

const props = defineProps<{ report: WeeklyStudy; subject: string; historyId: string }>()
const emit = defineEmits<{
  (event: 'update:historyId', value: string): void
  (event: 'view-question', question: StudyEvidence): void
}>()

const histories = computed(() => props.report.histories ?? [])
const history = computed(() => histories.value.find(item => item.id === props.historyId)
  ?? histories.value.find(item => item.findings.length) ?? histories.value[0])
const historyReviews = computed(() => (props.report.reviewEvidence ?? [])
  .filter(item => item.pointId === history.value?.id.normalize('NFKC')))
</script>

<template>
  <section v-if="subject && histories.length" class="panel study-history">
    <div class="section-head">
      <h3>知识点掌握变化</h3>
      <el-select :model-value="history?.id" aria-label="知识点" @update:model-value="emit('update:historyId', $event)">
        <el-option v-for="item in histories" :key="item.id" :label="item.name" :value="item.id" />
      </el-select>
    </div>
    <template v-if="history">
      <p><strong>{{ history.name }} · {{ history.status }}</strong></p>
      <div class="study-heat" aria-label="六周知识点表现">
        <div v-for="cell in history.weeks" :key="cell.week"
             :data-outcome="cell.wrong ? 'wrong' : cell.correct ? 'correct' : cell.blank ? 'blank' : 'uncertain'">
          <strong>{{ dateLabel(cell.week) }} 当周</strong>
          <span v-if="cell.correct + cell.wrong + cell.blank + cell.uncertain">
            对 {{ cell.correct }} · 错 {{ cell.wrong }} · 空白 {{ cell.blank }}
            <small>{{ cell.distinctQuestions }} 道不同题 · {{ cell.uncertain }} 题证据不足</small>
          </span>
          <span v-else>暂无作答</span>
        </div>
      </div>
      <article v-for="finding in history.findings" :key="finding.message + finding.evidence.map(item => item.questionId).join(',')">
        <h4>{{ finding.message }}</h4>
        <p>{{ finding.verification }}</p>
        <el-button v-for="item in finding.evidence" :key="item.practiceId + ':' + item.questionId"
                   link type="primary" @click="emit('view-question', item)">{{ item.title }} · 第 {{ item.questionNo }} 题</el-button>
      </article>
      <h4>掌握变化</h4>
      <p v-if="!history.changes.length" class="muted">暂无足够的新题作答证据确认变化。</p>
      <ol v-else>
        <li v-for="(change, index) in history.changes" :key="index">
          {{ change.time.slice(0, 10) }} · {{ change.status }}
          <span v-if="change.daysSinceFirstWrong != null"> · 距首次观察到答错 {{ change.daysSinceFirstWrong }} 天</span>
          <el-button v-for="item in change.evidence" :key="item.practiceId + ':' + item.questionId"
                     link type="primary" @click="emit('view-question', item)">{{ item.title }} · 第 {{ item.questionNo }} 题</el-button>
        </li>
      </ol>
      <details>
        <summary>查看逐题时间线</summary>
        <template v-if="historyReviews.length">
          <h5>复习自查</h5>
          <ul>
            <li v-for="item in historyReviews" :key="item.time + item.question.questionId">
              {{ item.time.slice(0, 10) }} · {{ item.variant ? '变式练习' : '原题复习' }} · {{ item.correct ? '自查答对' : '自查答错' }}
              <el-button link type="primary" @click="emit('view-question', item.question)">
                {{ item.question.title }} · 第 {{ item.question.questionNo }} 题
              </el-button>
            </li>
          </ul>
        </template>
        <ol>
          <li v-for="item in history.observations" :key="item.question.practiceId + ':' + item.question.questionId">
            {{ item.time.slice(0, 10) }} · {{ outcomeLabels[item.outcome] }}
            <span v-if="item.repeated"> · 再次遇到同题</span>
            <el-button link type="primary" @click="emit('view-question', item.question)">
              {{ item.question.title }} · 第 {{ item.question.questionNo }} 题
            </el-button>
          </li>
        </ol>
      </details>
    </template>
  </section>
  <section v-if="subject && report.paperMaps?.length" class="panel">
    <h3>本期试卷作答地图</h3>
    <details v-for="paper in report.paperMaps" :key="paper.practiceId">
      <summary>{{ paper.title }} · {{ paper.questions.length }} 题</summary>
      <p v-if="paper.notice" class="muted">{{ paper.notice }}</p>
      <div class="study-map">
        <button v-for="item in paper.questions" :key="item.question.questionId" type="button"
                :data-outcome="item.outcome" @click="emit('view-question', item.question)">
          {{ item.question.questionNo }} · {{ outcomeLabels[item.outcome] }}
        </button>
      </div>
    </details>
  </section>
</template>

<style scoped src="../weekly-profile.css"></style>
