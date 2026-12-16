<script setup lang="ts">
import { computed } from 'vue'
import type { StudyEvidence, WeeklyStudy } from '@/api/exam'
import StudyRadar from '@/components/StudyRadar.vue'
import { percent, subjectLabel } from '../weeklyReportFormat'

const props = defineProps<{ report: WeeklyStudy; subject: string }>()
const emit = defineEmits<{
  (event: 'update:subject', value: string): void
  (event: 'open-evidence', title: string, entries: StudyEvidence[]): void
}>()

const subjectResults = computed(() => props.report.subjectResults ?? [])
const assessedPoints = computed(() => (props.report.points ?? []).filter(point => point.currentCount > 0))
const radarAxes = computed(() => props.subject
  ? assessedPoints.value.slice(0, 6).map(point => ({
      name: point.name, rate: Math.round(100 * point.currentCorrect / point.currentCount)
    }))
  : subjectResults.value.filter(row => Number(row.graded) + Number(row.blank) > 0).map(row => ({
      name: subjectLabel(row.subject), rate: Math.round(100 * Number(row.correct) / (Number(row.graded) + Number(row.blank)))
    })))
</script>

<template>
  <section class="panel">
    <div class="section-head">
      <h3>{{ subject ? subjectLabel(subject) + ' · 知识点掌握' : '各学科表现对比' }}</h3>
      <el-button v-if="subject" link type="primary" @click="emit('update:subject', '')">返回全部学科</el-button>
    </div>
    <p v-if="radarAxes.length" class="muted">{{ subject
      ? '展示本期最多 6 个已评估知识点，各项样本量见下表。'
      : '按本期作答统计。未作答计错，点击学科可查看单科详情。' }}</p>
    <StudyRadar v-if="radarAxes.length >= 3" :axes="radarAxes" />
    <p v-if="!subject && radarAxes.length > 0 && radarAxes.length < 3" class="muted">
      本期有 {{ radarAxes.length }} 科可比较。雷达图需要至少 3 科有作答数据，可切换月份或季度查看。
    </p>
    <ul v-if="radarAxes.length > 0 && radarAxes.length < 3" class="complexity-chart">
      <li v-for="axis in radarAxes" :key="axis.name">
        <div class="complexity-heading"><strong>{{ axis.name }}</strong><span>{{ axis.rate }}%</span></div>
        <el-progress :percentage="axis.rate" :show-text="false" :aria-label="axis.name + '正确率'" />
      </li>
    </ul>
    <p v-if="!radarAxes.length" class="muted">{{ subject ? '本期暂无可用于掌握统计的知识点作答。' : '本期暂无可统计正确率的学科作答。' }}</p>
    <el-table v-if="subjectResults.length" :data="subjectResults" row-key="subject" size="small">
      <el-table-column label="学科" min-width="110">
        <template #default="{ row }"><el-button link type="primary" @click="emit('update:subject', row.subject)">{{ subjectLabel(row.subject) }}</el-button></template>
      </el-table-column>
      <el-table-column label="本期答对" min-width="95">
        <template #default="{ row }">{{ Number(row.graded) + Number(row.blank) ? row.correct + '/' + (Number(row.graded) + Number(row.blank)) : '无已判定作答' }}</template>
      </el-table-column>
      <el-table-column label="正确率" min-width="80">
        <template #default="{ row }">{{ percent(row.correct, Number(row.graded) + Number(row.blank)) }}</template>
      </el-table-column>
      <el-table-column prop="blank" label="未作答" min-width="75" />
      <el-table-column prop="review" label="未判定" min-width="75" />
    </el-table>
    <el-table v-if="subject && assessedPoints.length" :data="assessedPoints.slice(0, 6)" row-key="id" size="small">
      <el-table-column prop="name" label="知识点" min-width="125" />
      <el-table-column label="本期答对" min-width="85">
        <template #default="{ row }">{{ row.currentCorrect }}/{{ row.currentCount }}</template>
      </el-table-column>
      <el-table-column prop="currentStatus" label="掌握状态" min-width="110" />
      <el-table-column label="题目依据" min-width="95">
        <template #default="{ row }">
          <el-button v-if="row.evidence.length" link type="primary" @click="emit('open-evidence', row.name + ' · 错题', row.evidence)">查看错题</el-button>
          <span v-else>—</span>
        </template>
      </el-table-column>
    </el-table>
  </section>
</template>

<style scoped src="../weekly-profile.css"></style>
